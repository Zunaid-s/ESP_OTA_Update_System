"""Tests for Stage 30 CLI commands: firmware, assignments, and history."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Callable

import httpx
import pytest
from typer.testing import CliRunner

from ota_cli.client import ApiClient
from ota_cli.config import SessionData, save_session
from ota_cli.main import app

runner = CliRunner()

CHIP_ID = "11111111-1111-1111-1111-111111111111"
GROUP_ID = "22222222-2222-2222-2222-222222222222"
DEVICE_ID = "44444444-4444-4444-4444-444444444444"
FW_ID = "66666666-6666-6666-6666-666666666666"
ASSIGN_ID = "77777777-7777-7777-7777-777777777777"
HIST_ID = "88888888-8888-8888-8888-888888888888"

SAMPLE_CHIP = {
    "id": CHIP_ID,
    "name": "NodeMCU-32S",
    "description": "ESP32 classic",
    "flashSize": 4194304,
    "createdAt": "2026-12-01T10:00:00",
    "deviceCount": 2,
}

SAMPLE_GROUP = {
    "id": GROUP_ID,
    "name": "lab-bench",
    "description": "Lab devices",
    "createdAt": "2026-12-01T10:00:00",
    "updatedAt": "2026-12-01T10:00:00",
    "deviceCount": 2,
}

SAMPLE_FW = {
    "id": FW_ID,
    "version": "1.2.0",
    "chipTypeId": CHIP_ID,
    "chipTypeName": "NodeMCU-32S",
    "fileName": "app-1.2.0.bin",
    "fileSize": 1048576,
    "checksum": "abc123def456",
    "signature": "sig-xyz-001",
    "isGeneric": False,
    "description": "Bug fixes",
    "createdAt": "2026-12-20T10:00:00",
    "updatedAt": "2026-12-20T10:00:00",
}

SAMPLE_ASSIGN = {
    "id": ASSIGN_ID,
    "deviceId": None,
    "deviceName": None,
    "groupId": GROUP_ID,
    "groupName": "lab-bench",
    "firmwareImageId": FW_ID,
    "firmwareVersion": "1.2.0",
    "chipTypeName": "NodeMCU-32S",
    "status": "PENDING",
    "createdAt": "2026-12-29T01:00:00",
    "updatedAt": "2026-12-29T01:00:00",
}

SAMPLE_CONFLICT = {
    "status": 409,
    "error": "Conflict",
    "message": "Target group has busy assignments and uncovered boards.",
    "path": "/api/update-assignments",
    "overridePossible": True,
    "compatibleDeviceCount": 2,
    "busyAssignments": [
        {
            "deviceId": DEVICE_ID,
            "deviceName": "sensor-01",
            "chipTypeName": "NodeMCU-32S",
            "assignmentId": ASSIGN_ID,
            "assignmentStatus": "PENDING",
            "firmwareVersion": "1.1.0",
            "source": "GROUP",
        }
    ],
    "uncoveredDevices": [
        {
            "deviceId": "99999999-9999-9999-9999-999999999999",
            "deviceName": "c3-node",
            "chipTypeName": "ESP32-C3",
        }
    ],
    "requiredConfirmations": ["OVERRIDE_BUSY", "UNCOVERED_BOARDS"],
}

SAMPLE_HISTORY = {
    "id": HIST_ID,
    "deviceId": DEVICE_ID,
    "deviceName": "sensor-01",
    "assignmentId": ASSIGN_ID,
    "firmwareImageId": FW_ID,
    "firmwareVersion": "1.2.0",
    "previousVersion": "1.1.0",
    "newVersion": "1.2.0",
    "status": "SUCCESS",
    "errorMessage": None,
    "startedAt": "2026-12-29T01:05:00",
    "completedAt": "2026-12-29T01:06:00",
    "createdAt": "2026-12-29T01:05:00",
}

SAMPLE_OUTCOME = {
    "assignmentId": ASSIGN_ID,
    "assignmentStatus": "PARTIALLY_COMPLETED",
    "target": "group:lab-bench",
    "firmwareVersion": "1.2.0",
    "chipTypeName": "NodeMCU-32S",
    "expectedCount": 2,
    "succeededCount": 1,
    "failedCount": 1,
    "rolledBackCount": 0,
    "notReportedCount": 0,
    "devices": [
        {
            "deviceId": DEVICE_ID,
            "deviceName": "sensor-01",
            "chipTypeName": "NodeMCU-32S",
            "status": "SUCCESS",
            "previousVersion": "1.1.0",
            "newVersion": "1.2.0",
            "errorMessage": None,
            "deviceArchived": False,
        }
    ],
    "options": ["RETRY_FAILED", "LEAVE_AS_IS", "UPDATE_INDIVIDUALLY"],
}


@pytest.fixture(autouse=True)
def isolated_auth(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("OTA_CLI_CONFIG_DIR", str(tmp_path / "cfg"))
    monkeypatch.delenv("OTA_BASE_URL", raising=False)
    save_session(
        SessionData(
            base_url="http://localhost:8080",
            jsessionid="sess-test",
            xsrf_token="csrf-test",
            username="admin",
            role="ROLE_ADMIN",
        )
    )


def _install_transport(
    monkeypatch: pytest.MonkeyPatch,
    handler: Callable[[httpx.Request], httpx.Response],
) -> None:
    real_init = ApiClient.__init__

    def patched_init(self: ApiClient, *args: object, **kwargs: object) -> None:
        kwargs["transport"] = httpx.MockTransport(handler)
        real_init(self, *args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(ApiClient, "__init__", patched_init)


def test_firmware_upload_validation_and_crud(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    bin_file = tmp_path / "app-1.2.0.bin"
    bin_file.write_bytes(b"\xe9\x00\x01\x02firmware-bytes")
    bad_file = tmp_path / "notes.txt"
    bad_file.write_text("not a binary")

    calls: list[tuple[str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path))
        if req.method == "GET" and req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        if req.method == "POST" and req.url.path == "/api/firmware/upload":
            assert req.headers.get("x-xsrf-token") == "csrf-test"
            assert "multipart/form-data" in req.headers.get("content-type", "")
            raw = req.read()
            assert b"app-1.2.0.bin" in raw
            assert b"sig-xyz-001" in raw
            assert b"firmware-bytes" in raw
            return httpx.Response(201, json=SAMPLE_FW)
        if req.method == "GET" and req.url.path == "/api/firmware":
            return httpx.Response(200, json=[SAMPLE_FW])
        if req.method == "GET" and req.url.path == f"/api/firmware/by-chip-type/{CHIP_ID}":
            return httpx.Response(200, json=[SAMPLE_FW])
        if req.method == "GET" and req.url.path == "/api/firmware/by-version/1.2.0":
            return httpx.Response(200, json=[SAMPLE_FW])
        if req.method == "GET" and req.url.path == f"/api/firmware/{FW_ID}":
            return httpx.Response(200, json=SAMPLE_FW)
        if req.method == "PUT" and req.url.path == f"/api/firmware/{FW_ID}":
            body = json.loads(req.content.decode())
            assert body == {"description": "Updated", "isGeneric": True}
            return httpx.Response(200, json={**SAMPLE_FW, **body})
        if req.method == "DELETE" and req.url.path == f"/api/firmware/{FW_ID}":
            return httpx.Response(204)
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    # Local validation failures
    assert runner.invoke(app, ["firmware", "upload", str(tmp_path / "missing.bin"), "-v", "1.0.0", "--chip-type", CHIP_ID, "-s", "sig"]).exit_code == 1
    assert runner.invoke(app, ["firmware", "upload", str(bad_file), "-v", "1.0.0", "--chip-type", CHIP_ID, "-s", "sig"]).exit_code == 1
    assert runner.invoke(app, ["firmware", "upload", str(bin_file), "-v", "1.0.0", "--chip-type", CHIP_ID, "-s", "   "]).exit_code == 1
    # Missing both --signature and --sign-key rejected
    assert runner.invoke(app, ["firmware", "upload", str(bin_file), "-v", "1.0.0", "--chip-type", CHIP_ID]).exit_code == 1

    upload_res = runner.invoke(
        app,
        [
            "firmware",
            "upload",
            str(bin_file),
            "--version",
            "1.2.0",
            "--chip-type",
            "NodeMCU-32S",
            "--signature",
            "sig-xyz-001",
            "--description",
            "Bug fixes",
        ],
    )
    assert upload_res.exit_code == 0
    assert "app-1.2.0.bin" in upload_res.stdout

    assert "1.2.0" in runner.invoke(app, ["firmware", "list"]).stdout
    assert json.loads(runner.invoke(app, ["firmware", "list", "--chip-type", "NodeMCU-32S", "--json"]).stdout)[0]["id"] == FW_ID
    assert json.loads(runner.invoke(app, ["firmware", "list", "--version", "1.2.0", "--json"]).stdout)[0]["id"] == FW_ID
    assert runner.invoke(app, ["firmware", "list", "--chip-type", CHIP_ID, "--version", "1.2.0"]).exit_code == 1

    assert "abc123def456" in runner.invoke(app, ["firmware", "get", FW_ID]).stdout
    assert runner.invoke(app, ["firmware", "update", FW_ID]).exit_code == 1
    assert runner.invoke(app, ["firmware", "update", FW_ID, "--description", "Updated", "--generic"]).exit_code == 0

    abort_res = runner.invoke(app, ["firmware", "delete", FW_ID], input="n\n")
    assert abort_res.exit_code == 0
    assert ("DELETE", f"/api/firmware/{FW_ID}") not in calls
    assert runner.invoke(app, ["firmware", "delete", FW_ID, "--yes"]).exit_code == 0


def test_assignments_crud_and_409_conflict_report(monkeypatch: pytest.MonkeyPatch) -> None:
    attempt = {"count": 0}
    calls: list[tuple[str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path))
        if req.method == "GET" and req.url.path == "/api/device-groups":
            return httpx.Response(200, json=[SAMPLE_GROUP])
        if req.method == "POST" and req.url.path == "/api/update-assignments":
            body = json.loads(req.content.decode())
            attempt["count"] += 1
            if not body.get("confirmOverride"):
                return httpx.Response(409, json=SAMPLE_CONFLICT)
            assert body["groupId"] == GROUP_ID
            assert body["confirmUncoveredBoards"] is True
            assert body["abandonPrevious"] is True
            return httpx.Response(201, json=SAMPLE_ASSIGN)
        if req.method == "GET" and req.url.path == "/api/update-assignments":
            return httpx.Response(200, json=[SAMPLE_ASSIGN])
        if req.method == "GET" and req.url.path == f"/api/update-assignments/by-group/{GROUP_ID}":
            return httpx.Response(200, json=[SAMPLE_ASSIGN])
        if req.method == "GET" and req.url.path == f"/api/update-assignments/by-device/{DEVICE_ID}":
            return httpx.Response(200, json=[SAMPLE_ASSIGN])
        if req.method == "GET" and req.url.path == f"/api/update-assignments/{ASSIGN_ID}":
            return httpx.Response(200, json=SAMPLE_ASSIGN)
        if req.method == "DELETE" and req.url.path == f"/api/update-assignments/{ASSIGN_ID}":
            return httpx.Response(200, json={**SAMPLE_ASSIGN, "status": "CANCELLED"})
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    # XOR validation
    assert runner.invoke(app, ["assignments", "create", "--firmware-id", FW_ID]).exit_code == 1
    assert runner.invoke(app, ["assignments", "create", "--firmware-id", FW_ID, "--device-id", DEVICE_ID, "--group", GROUP_ID]).exit_code == 1

    # 409 conflict prints full report and exits 1
    conflict_res = runner.invoke(
        app,
        ["assignments", "create", "--firmware-id", FW_ID, "--group", "lab-bench"],
        env={"COLUMNS": "180"},
    )
    assert conflict_res.exit_code == 1
    assert "HTTP 409" in conflict_res.stdout
    assert "sensor-01" in conflict_res.stdout
    assert "c3-node" in conflict_res.stdout
    assert "--confirm-override" in conflict_res.stdout
    assert "--confirm-uncovered-boards" in conflict_res.stdout

    # 409 with --json emits structured conflict report JSON
    conflict_json = runner.invoke(
        app,
        ["assignments", "create", "--firmware-id", FW_ID, "--group", GROUP_ID, "--json"],
    )
    assert conflict_json.exit_code == 1
    parsed = json.loads(conflict_json.stdout)
    assert parsed["requiredConfirmations"] == ["OVERRIDE_BUSY", "UNCOVERED_BOARDS"]

    # Confirmed retry succeeds
    ok_res = runner.invoke(
        app,
        [
            "assignments",
            "create",
            "--firmware-id",
            FW_ID,
            "--group",
            "lab-bench",
            "--confirm-override",
            "--confirm-uncovered-boards",
            "--abandon-previous",
        ],
    )
    assert ok_res.exit_code == 0
    assert ASSIGN_ID in ok_res.stdout

    assert json.loads(runner.invoke(app, ["assignments", "list", "--json"]).stdout)[0]["id"] == ASSIGN_ID
    assert json.loads(runner.invoke(app, ["assignments", "list", "--group", "lab-bench", "--json"]).stdout)[0]["id"] == ASSIGN_ID
    assert json.loads(runner.invoke(app, ["assignments", "list", "--device-id", DEVICE_ID, "--json"]).stdout)[0]["id"] == ASSIGN_ID
    assert runner.invoke(app, ["assignments", "list", "--group", GROUP_ID, "--device-id", DEVICE_ID]).exit_code == 1
    assert ASSIGN_ID in runner.invoke(app, ["assignments", "get", ASSIGN_ID]).stdout

    abort_res = runner.invoke(app, ["assignments", "cancel", ASSIGN_ID], input="n\n")
    assert abort_res.exit_code == 0
    assert ("DELETE", f"/api/update-assignments/{ASSIGN_ID}") not in calls
    cancel_res = runner.invoke(app, ["assignments", "cancel", ASSIGN_ID, "--yes"])
    assert cancel_res.exit_code == 0
    assert "CANCELLED" in cancel_res.stdout


def test_history_outcome_retry_and_settle(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[tuple[str, str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path, str(req.url.query.decode())))
        if req.method == "GET" and req.url.path == "/api/update-history":
            return httpx.Response(200, json=[SAMPLE_HISTORY])
        if req.method == "GET" and req.url.path == f"/api/update-history/device/{DEVICE_ID}":
            return httpx.Response(200, json=[SAMPLE_HISTORY])
        if req.method == "GET" and req.url.path == f"/api/update-history/assignment/{ASSIGN_ID}":
            return httpx.Response(200, json=[SAMPLE_HISTORY])
        if req.method == "GET" and req.url.path == f"/api/update-history/{HIST_ID}":
            return httpx.Response(200, json=SAMPLE_HISTORY)
        if req.method == "GET" and req.url.path == f"/api/update-history/assignment/{ASSIGN_ID}/outcome":
            return httpx.Response(200, json=SAMPLE_OUTCOME)
        if req.method == "POST" and req.url.path == f"/api/update-history/assignment/{ASSIGN_ID}/retry":
            return httpx.Response(200, json={**SAMPLE_OUTCOME, "assignmentStatus": "IN_PROGRESS"})
        if req.method == "POST" and req.url.path == f"/api/update-history/assignment/{ASSIGN_ID}/settle":
            assert req.url.params.get("action") == "LEAVE_AS_IS"
            return httpx.Response(200, json={**SAMPLE_OUTCOME, "assignmentStatus": "COMPLETED"})
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    assert json.loads(runner.invoke(app, ["history", "list", "--json"]).stdout)[0]["id"] == HIST_ID
    assert json.loads(runner.invoke(app, ["history", "list", "--device-id", DEVICE_ID, "--json"]).stdout)[0]["id"] == HIST_ID
    assert json.loads(runner.invoke(app, ["history", "list", "--assignment-id", ASSIGN_ID, "--json"]).stdout)[0]["id"] == HIST_ID
    assert runner.invoke(app, ["history", "list", "--device-id", DEVICE_ID, "--assignment-id", ASSIGN_ID]).exit_code == 1
    assert "SUCCESS" in runner.invoke(app, ["history", "get", HIST_ID]).stdout

    outcome_res = runner.invoke(app, ["history", "outcome", ASSIGN_ID], env={"COLUMNS": "180"})
    assert outcome_res.exit_code == 0
    assert "PARTIALLY_COMPLETED" in outcome_res.stdout
    assert "RETRY_FAILED" in outcome_res.stdout
    assert "sensor-01" in outcome_res.stdout

    assert runner.invoke(app, ["history", "retry", ASSIGN_ID], input="n\n").exit_code == 0
    retry_res = runner.invoke(app, ["history", "retry", ASSIGN_ID, "--yes"])
    assert retry_res.exit_code == 0
    assert "IN_PROGRESS" in retry_res.stdout

    settle_res = runner.invoke(app, ["history", "settle", ASSIGN_ID, "--action", "leave_as_is", "--yes"])
    assert settle_res.exit_code == 0
    assert "COMPLETED" in settle_res.stdout
