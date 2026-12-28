"""Tests for Stage 29 CLI commands: chip-types, groups, devices, and pairing."""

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
GROUP_ID_1 = "22222222-2222-2222-2222-222222222222"
GROUP_ID_2 = "33333333-3333-3333-3333-333333333333"
DEVICE_ID = "44444444-4444-4444-4444-444444444444"
FULL_API_KEY = "sk_live_0123456789abcdef9999"

SAMPLE_CHIP = {
    "id": CHIP_ID,
    "name": "NodeMCU-32S",
    "description": "ESP32 classic dev board",
    "flashSize": 4194304,
    "createdAt": "2026-12-01T10:00:00",
    "deviceCount": 1,
}

SAMPLE_GROUP_1 = {
    "id": GROUP_ID_1,
    "name": "NodeMCU-32S",
    "description": "Auto-created group",
    "createdAt": "2026-12-01T10:00:00",
    "updatedAt": "2026-12-01T10:00:00",
    "deviceCount": 1,
}

SAMPLE_GROUP_2 = {
    "id": GROUP_ID_2,
    "name": "lab-bench",
    "description": "Lab devices",
    "createdAt": "2026-12-02T10:00:00",
    "updatedAt": "2026-12-02T10:00:00",
    "deviceCount": 1,
}

SAMPLE_DEVICE = {
    "id": DEVICE_ID,
    "name": "sensor-01",
    "chipTypeId": CHIP_ID,
    "chipTypeName": "NodeMCU-32S",
    "macAddress": "AA:BB:CC:DD:EE:FF",
    "apiKey": FULL_API_KEY,
    "currentFirmwareVersion": "1.2.3",
    "status": "ACTIVE",
    "lastSeenAt": "2026-12-29T01:00:00",
    "createdAt": "2026-12-01T11:00:00",
    "updatedAt": "2026-12-29T01:00:00",
    "groups": [{"id": GROUP_ID_1, "name": "NodeMCU-32S"}],
}

SAMPLE_PAIRING = {
    "id": "55555555-5555-5555-5555-555555555555",
    "tempId": "AB12CD34",
    "deviceName": "new-node",
    "chipTypeId": CHIP_ID,
    "chipTypeName": "NodeMCU-32S",
    "groupIds": [GROUP_ID_2],
    "status": "PENDING",
    "deviceId": None,
    "claimedMacAddress": None,
    "expiresAt": "2026-12-29T02:10:00",
    "claimedAt": None,
    "createdAt": "2026-12-29T02:00:00",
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


def test_chip_types_crud(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[tuple[str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path))
        if req.method == "GET" and req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        if req.method == "GET" and req.url.path == f"/api/chip-types/{CHIP_ID}":
            return httpx.Response(200, json=SAMPLE_CHIP)
        if req.method == "POST" and req.url.path == "/api/chip-types":
            assert req.headers.get("x-xsrf-token") == "csrf-test"
            body = json.loads(req.content.decode())
            assert body == {"name": "ESP32-C6", "flashSize": 4194304, "description": "WiFi 6"}
            return httpx.Response(201, json={**SAMPLE_CHIP, **body})
        if req.method == "PUT" and req.url.path == f"/api/chip-types/{CHIP_ID}":
            body = json.loads(req.content.decode())
            assert body == {"flashSize": 8388608}
            return httpx.Response(200, json={**SAMPLE_CHIP, **body})
        if req.method == "DELETE" and req.url.path == f"/api/chip-types/{CHIP_ID}":
            return httpx.Response(204)
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    assert "NodeMCU-32S" in runner.invoke(app, ["chip-types", "list"]).stdout
    json_res = runner.invoke(app, ["chip-types", "list", "--json"])
    assert json.loads(json_res.stdout)[0]["id"] == CHIP_ID

    assert "4 MB" in runner.invoke(app, ["chip-types", "get", CHIP_ID]).stdout
    create_res = runner.invoke(
        app,
        ["chip-types", "create", "--name", "ESP32-C6", "--flash-size", "4194304", "--description", "WiFi 6"],
    )
    assert create_res.exit_code == 0
    assert "ESP32-C6" in create_res.stdout

    assert runner.invoke(app, ["chip-types", "update", CHIP_ID]).exit_code == 1
    assert runner.invoke(app, ["chip-types", "update", CHIP_ID, "--flash-size", "8388608"]).exit_code == 0

    abort_res = runner.invoke(app, ["chip-types", "delete", CHIP_ID], input="n\n")
    assert abort_res.exit_code == 0
    assert ("DELETE", f"/api/chip-types/{CHIP_ID}") not in calls

    del_res = runner.invoke(app, ["chip-types", "delete", CHIP_ID, "--yes"])
    assert del_res.exit_code == 0
    assert ("DELETE", f"/api/chip-types/{CHIP_ID}") in calls


def test_groups_crud_and_device_masking(monkeypatch: pytest.MonkeyPatch) -> None:
    def handler(req: httpx.Request) -> httpx.Response:
        if req.method == "GET" and req.url.path == "/api/device-groups":
            return httpx.Response(200, json=[SAMPLE_GROUP_1, SAMPLE_GROUP_2])
        if req.method == "GET" and req.url.path == f"/api/device-groups/{GROUP_ID_2}":
            return httpx.Response(200, json=SAMPLE_GROUP_2)
        if req.method == "GET" and req.url.path == f"/api/device-groups/{GROUP_ID_2}/devices":
            return httpx.Response(200, json=[SAMPLE_DEVICE])
        if req.method == "POST" and req.url.path == "/api/device-groups":
            body = json.loads(req.content.decode())
            return httpx.Response(201, json={**SAMPLE_GROUP_2, **body})
        if req.method == "PUT" and req.url.path == f"/api/device-groups/{GROUP_ID_2}":
            body = json.loads(req.content.decode())
            return httpx.Response(200, json={**SAMPLE_GROUP_2, **body})
        if req.method == "DELETE" and req.url.path == f"/api/device-groups/{GROUP_ID_2}":
            return httpx.Response(204)
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    assert "lab-bench" in runner.invoke(app, ["groups", "list"]).stdout
    assert "Lab devices" in runner.invoke(app, ["groups", "get", GROUP_ID_2]).stdout

    masked_res = runner.invoke(app, ["groups", "devices", GROUP_ID_2, "--json"])
    assert FULL_API_KEY not in masked_res.stdout
    assert "sk_l...9999" in masked_res.stdout

    shown_res = runner.invoke(app, ["groups", "devices", GROUP_ID_2, "--show-key", "--json"])
    assert FULL_API_KEY in shown_res.stdout

    assert runner.invoke(app, ["groups", "create", "--name", "field-nodes"]).exit_code == 0
    assert runner.invoke(app, ["groups", "update", GROUP_ID_2, "--description", "Updated"]).exit_code == 0
    assert runner.invoke(app, ["groups", "delete", GROUP_ID_2, "--yes"]).exit_code == 0


def test_devices_commands_name_resolution_and_api_key_masking(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[tuple[str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path))
        if req.method == "GET" and req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        if req.method == "GET" and req.url.path == "/api/device-groups":
            return httpx.Response(200, json=[SAMPLE_GROUP_1, SAMPLE_GROUP_2])
        if req.method == "GET" and req.url.path == "/api/devices":
            return httpx.Response(200, json=[SAMPLE_DEVICE])
        if req.method == "GET" and req.url.path == f"/api/devices/{DEVICE_ID}":
            return httpx.Response(200, json=SAMPLE_DEVICE)
        if req.method == "GET" and req.url.path == "/api/devices/by-mac/AA:BB:CC:DD:EE:FF":
            return httpx.Response(200, json=SAMPLE_DEVICE)
        if req.method == "GET" and req.url.path == f"/api/devices/by-api-key/{FULL_API_KEY}":
            return httpx.Response(200, json=SAMPLE_DEVICE)
        if req.method == "POST" and req.url.path == "/api/devices":
            body = json.loads(req.content.decode())
            assert body["chipTypeId"] == CHIP_ID
            assert set(body["groupIds"]) == {GROUP_ID_1, GROUP_ID_2}
            return httpx.Response(201, json=SAMPLE_DEVICE)
        if req.method == "PUT" and req.url.path == f"/api/devices/{DEVICE_ID}":
            body = json.loads(req.content.decode())
            assert body == {"name": "sensor-renamed", "status": "INACTIVE"}
            return httpx.Response(200, json={**SAMPLE_DEVICE, **body})
        if req.method == "POST" and req.url.path == f"/api/devices/{DEVICE_ID}/groups/{GROUP_ID_2}":
            return httpx.Response(200, json=SAMPLE_DEVICE)
        if req.method == "DELETE" and req.url.path == f"/api/devices/{DEVICE_ID}/groups/{GROUP_ID_2}":
            return httpx.Response(200, json=SAMPLE_DEVICE)
        if req.method == "DELETE" and req.url.path == f"/api/devices/{DEVICE_ID}":
            return httpx.Response(204)
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    # list masks key by default (table and --json)
    list_res = runner.invoke(app, ["devices", "list"], env={"COLUMNS": "180"})
    assert list_res.exit_code == 0
    assert FULL_API_KEY not in list_res.stdout
    assert "sk_l...9999" in list_res.stdout

    list_masked_json = runner.invoke(app, ["devices", "list", "--json"])
    assert list_masked_json.exit_code == 0
    assert FULL_API_KEY not in list_masked_json.stdout
    assert json.loads(list_masked_json.stdout)[0]["apiKey"] == "sk_l...9999"

    list_show = runner.invoke(app, ["devices", "list", "--show-key", "--json"])
    assert FULL_API_KEY in list_show.stdout

    # get shows key by default, --hide-key masks
    assert FULL_API_KEY in runner.invoke(app, ["devices", "get", DEVICE_ID]).stdout
    hide_res = runner.invoke(app, ["devices", "get", DEVICE_ID, "--hide-key"])
    assert FULL_API_KEY not in hide_res.stdout
    assert "sk_l...9999" in hide_res.stdout

    assert runner.invoke(app, ["devices", "by-mac", "AA:BB:CC:DD:EE:FF"]).exit_code == 0
    assert runner.invoke(app, ["devices", "by-api-key", FULL_API_KEY]).exit_code == 0

    # create resolves chip type name + two group names with a single /api/device-groups fetch
    calls.clear()
    create_res = runner.invoke(
        app,
        [
            "devices",
            "create",
            "--name",
            "sensor-01",
            "--mac",
            "AA:BB:CC:DD:EE:FF",
            "--chip-type",
            "NodeMCU-32S",
            "--group",
            "NodeMCU-32S",
            "--group",
            "lab-bench",
        ],
    )
    assert create_res.exit_code == 0
    assert FULL_API_KEY in create_res.stdout
    assert calls.count(("GET", "/api/device-groups")) == 1

    # update, add-group by name, remove-group by name, delete
    assert runner.invoke(app, ["devices", "update", DEVICE_ID, "--name", "sensor-renamed", "--status", "inactive"]).exit_code == 0
    assert runner.invoke(app, ["devices", "add-group", DEVICE_ID, "lab-bench"]).exit_code == 0
    assert runner.invoke(app, ["devices", "remove-group", DEVICE_ID, "lab-bench"]).exit_code == 0

    abort_res = runner.invoke(app, ["devices", "delete", DEVICE_ID], input="n\n")
    assert abort_res.exit_code == 0
    assert ("DELETE", f"/api/devices/{DEVICE_ID}") not in calls
    assert runner.invoke(app, ["devices", "delete", DEVICE_ID, "--yes"]).exit_code == 0


def test_unknown_chip_type_name_returns_error(monkeypatch: pytest.MonkeyPatch) -> None:
    def handler(req: httpx.Request) -> httpx.Response:
        if req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)
    res = runner.invoke(
        app,
        [
            "devices",
            "create",
            "--name",
            "x",
            "--mac",
            "AA:BB:CC:DD:EE:FF",
            "--chip-type",
            "DOES-NOT-EXIST",
        ],
    )
    assert res.exit_code == 1
    assert "not found" in res.stdout


def test_pairing_commands(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[tuple[str, str]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        calls.append((req.method, req.url.path))
        if req.method == "GET" and req.url.path == "/api/chip-types":
            return httpx.Response(200, json=[SAMPLE_CHIP])
        if req.method == "GET" and req.url.path == "/api/device-groups":
            return httpx.Response(200, json=[SAMPLE_GROUP_1, SAMPLE_GROUP_2])
        if req.method == "POST" and req.url.path == "/api/pairing/initiate":
            body = json.loads(req.content.decode())
            assert body == {
                "name": "new-node",
                "chipTypeId": CHIP_ID,
                "groupIds": [GROUP_ID_2],
                "ttlMinutes": 15,
            }
            return httpx.Response(201, json=SAMPLE_PAIRING)
        if req.method == "GET" and req.url.path == "/api/pairing":
            return httpx.Response(200, json=[SAMPLE_PAIRING])
        if req.method == "GET" and req.url.path == "/api/pairing/AB12CD34":
            return httpx.Response(200, json=SAMPLE_PAIRING)
        if req.method == "DELETE" and req.url.path == "/api/pairing/AB12CD34":
            return httpx.Response(200, json={**SAMPLE_PAIRING, "status": "CANCELLED"})
        return httpx.Response(404)

    _install_transport(monkeypatch, handler)

    init_res = runner.invoke(
        app,
        [
            "pairing",
            "initiate",
            "--name",
            "new-node",
            "--chip-type",
            "NodeMCU-32S",
            "--group",
            "lab-bench",
            "--ttl-minutes",
            "15",
        ],
    )
    assert init_res.exit_code == 0
    assert "AB12CD34" in init_res.stdout

    assert "AB12CD34" in runner.invoke(app, ["pairing", "list"]).stdout
    assert json.loads(runner.invoke(app, ["pairing", "get", "AB12CD34", "--json"]).stdout)["status"] == "PENDING"

    abort_res = runner.invoke(app, ["pairing", "cancel", "AB12CD34"], input="n\n")
    assert abort_res.exit_code == 0
    assert ("DELETE", "/api/pairing/AB12CD34") not in calls

    cancel_res = runner.invoke(app, ["pairing", "cancel", "AB12CD34", "--yes"])
    assert cancel_res.exit_code == 0
    assert "CANCELLED" in cancel_res.stdout
