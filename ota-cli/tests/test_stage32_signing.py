"""Tests for Stage 32 offline ECDSA P-256 firmware signing CLI commands."""

from __future__ import annotations

import base64
import os
import shutil
import stat
import subprocess
from pathlib import Path

import httpx
import pytest
from typer.testing import CliRunner

from ota_cli.client import ApiClient
from ota_cli.config import SessionData, save_session
from ota_cli.main import app
from ota_cli.signing import verify_file_ecdsa_p256

runner = CliRunner()

CHIP_ID = "11111111-1111-1111-1111-111111111111"
SAMPLE_CHIP = {
    "id": CHIP_ID,
    "name": "NodeMCU-32S",
    "description": "ESP32 classic",
    "flashSize": 4194304,
    "createdAt": "2026-12-01T10:00:00",
    "deviceCount": 1,
}
SAMPLE_FW = {
    "id": "66666666-6666-6666-6666-666666666666",
    "version": "2.0.0",
    "chipTypeId": CHIP_ID,
    "chipTypeName": "NodeMCU-32S",
    "fileName": "signed.bin",
    "fileSize": 18,
    "checksum": "a" * 64,
    "signature": "placeholder",
    "isGeneric": False,
    "description": "Signed release",
    "createdAt": "2026-12-31T10:00:00",
    "updatedAt": "2026-12-31T10:00:00",
}


def test_keygen_sign_verify_and_openssl_interop(tmp_path: Path) -> None:
    keys_dir = tmp_path / "keys"
    res = runner.invoke(app, ["signing", "keygen", "--out-dir", str(keys_dir)])
    assert res.exit_code == 0

    priv = keys_dir / "firmware_private.pem"
    pub = keys_dir / "firmware_public.pem"
    hdr = keys_dir / "signing_public_key.h"
    assert priv.exists() and pub.exists() and hdr.exists()
    assert "BEGIN PUBLIC KEY" in hdr.read_text(encoding="utf-8")
    assert "SIGNING_PUBLIC_KEY_PEM" in hdr.read_text(encoding="utf-8")

    if os.name == "posix":
        assert stat.S_IMODE(priv.stat().st_mode) == 0o600

    # Refuses overwrite without --force
    assert runner.invoke(app, ["signing", "keygen", "--out-dir", str(keys_dir)]).exit_code == 1
    assert runner.invoke(app, ["signing", "keygen", "--out-dir", str(keys_dir), "--force"]).exit_code == 0

    fw = tmp_path / "app.bin"
    fw.write_bytes(b"real-esp32-binary-payload")

    sign_res = runner.invoke(app, ["signing", "sign", str(fw), "--key", str(priv)])
    assert sign_res.exit_code == 0
    sig_b64 = sign_res.stdout.strip()
    assert sig_b64

    verify_ok = runner.invoke(
        app, ["signing", "verify", str(fw), "--signature", sig_b64, "--public-key", str(pub)]
    )
    assert verify_ok.exit_code == 0
    assert "VALID" in verify_ok.stdout

    # Tampered firmware fails verification
    tampered = tmp_path / "tampered.bin"
    tampered.write_bytes(b"tampered-esp32-binary-payload")
    verify_bad = runner.invoke(
        app, ["signing", "verify", str(tampered), "--signature", sig_b64, "--public-key", str(pub)]
    )
    assert verify_bad.exit_code == 1
    assert "INVALID" in verify_bad.stdout

    # Verify interoperability with OpenSSL CLI if installed
    if shutil.which("openssl"):
        sig_file = tmp_path / "app.sig"
        sig_file.write_bytes(base64.b64decode(sig_b64))
        proc = subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", str(pub), "-signature", str(sig_file), str(fw)],
            capture_output=True,
            text=True,
        )
        assert proc.returncode == 0
        assert "Verified OK" in proc.stdout


def test_firmware_upload_sign_key_xor_and_local_signing(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("OTA_CLI_CONFIG_DIR", str(tmp_path / "cfg"))
    save_session(
        SessionData(
            base_url="http://localhost:8080",
            jsessionid="sess-test",
            xsrf_token="csrf-test",
            username="admin",
            role="ROLE_ADMIN",
        )
    )

    keys_dir = tmp_path / "keys"
    assert runner.invoke(app, ["signing", "keygen", "--out-dir", str(keys_dir)]).exit_code == 0
    priv = keys_dir / "firmware_private.pem"
    pub = keys_dir / "firmware_public.pem"

    fw = tmp_path / "signed.bin"
    fw.write_bytes(b"signed-ota-payload")

    captured_sig: dict[str, str] = {}

    def handler(req: httpx.Request) -> httpx.Response:
        if req.method == "GET" and req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        if req.method == "POST" and req.url.path == "/api/firmware/upload":
            raw = req.read().decode("latin1")
            # Extract multipart signature field value
            marker = 'name="signature"\r\n\r\n'
            idx = raw.index(marker) + len(marker)
            sig = raw[idx : raw.index("\r\n", idx)]
            captured_sig["value"] = sig
            return httpx.Response(201, json={**SAMPLE_FW, "signature": sig})
        return httpx.Response(404)

    real_init = ApiClient.__init__

    def patched_init(self: ApiClient, *args: object, **kwargs: object) -> None:
        kwargs["transport"] = httpx.MockTransport(handler)
        real_init(self, *args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(ApiClient, "__init__", patched_init)

    # Rejects passing both --signature and --sign-key
    both = runner.invoke(
        app,
        ["firmware", "upload", str(fw), "-v", "2.0.0", "--chip-type", CHIP_ID, "-s", "abc", "-k", str(priv)],
    )
    assert both.exit_code == 1

    # Signs locally with --sign-key and uploads valid signature
    ok = runner.invoke(
        app,
        ["firmware", "upload", str(fw), "-v", "2.0.0", "--chip-type", "NodeMCU-32S", "--sign-key", str(priv)],
    )
    assert ok.exit_code == 0
    assert verify_file_ecdsa_p256(fw, captured_sig["value"], pub) is True
