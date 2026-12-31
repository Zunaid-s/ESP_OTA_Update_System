"""Unit tests for ota-cli config, HTTP/CSRF client, and Typer commands."""

from __future__ import annotations

import json
import os
import stat
from pathlib import Path

import httpx
import pytest
from typer.testing import CliRunner

from ota_cli.client import ApiClient, ApiError
from ota_cli.config import SessionData, get_session_path, load_config, load_session, save_session
from ota_cli.main import app

runner = CliRunner()


@pytest.fixture(autouse=True)
def isolated_config(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    cfg_dir = tmp_path / "ota-cli-cfg"
    monkeypatch.setenv("OTA_CLI_CONFIG_DIR", str(cfg_dir))
    monkeypatch.delenv("OTA_BASE_URL", raising=False)
    return cfg_dir


def test_config_set_url_and_show() -> None:
    res = runner.invoke(app, ["config", "set-url", "http://192.168.1.9:8080/"])
    assert res.exit_code == 0
    assert load_config().base_url == "http://192.168.1.9:8080"

    # Save a session and ensure `config show` does not expose raw JSESSIONID
    save_session(
        SessionData(
            base_url="http://192.168.1.9:8080",
            jsessionid="SUPER_SECRET_SESSION_ID",
            xsrf_token="xsrf-abc",
            username="admin",
            role="ROLE_ADMIN",
        )
    )
    show_res = runner.invoke(app, ["config", "show"])
    assert show_res.exit_code == 0
    assert "http://192.168.1.9:8080" in show_res.stdout
    assert "admin" in show_res.stdout
    assert "SUPER_SECRET_SESSION_ID" not in show_res.stdout


def test_config_set_url_rejects_invalid_scheme() -> None:
    res = runner.invoke(app, ["config", "set-url", "ftp://example.com"])
    assert res.exit_code == 1
    assert "Invalid server URL" in res.stdout


def test_session_file_permissions_are_0600() -> None:
    path = save_session(
        SessionData(
            base_url="http://localhost:8080",
            jsessionid="sess-123",
            xsrf_token="csrf-456",
            username="admin",
            role="ROLE_ADMIN",
        )
    )
    assert path.exists()
    if os.name == "posix":
        mode = stat.S_IMODE(path.stat().st_mode)
        assert mode == 0o600


def test_login_persists_session_and_csrf_and_mutating_requests_send_header() -> None:
    seen: list[tuple[str, str, dict[str, str]]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append((request.method, request.url.path, dict(request.headers)))
        if request.method == "POST" and request.url.path == "/api/auth/login":
            payload = json.loads(request.content.decode())
            assert payload == {"username": "admin", "password": "secret"}
            return httpx.Response(
                200,
                json={"username": "admin", "role": "ROLE_ADMIN", "authenticated": True},
                headers=[
                    ("Set-Cookie", "JSESSIONID=sess-abc; Path=/; HttpOnly"),
                    ("Set-Cookie", "XSRF-TOKEN=tok-xyz; Path=/"),
                ],
            )
        if request.method == "GET" and request.url.path == "/api/auth/me":
            assert "JSESSIONID=sess-abc" in request.headers.get("cookie", "")
            return httpx.Response(
                200,
                json={"username": "admin", "role": "ROLE_ADMIN", "authenticated": True},
            )
        if request.method == "POST" and request.url.path == "/api/chip-types":
            assert "JSESSIONID=sess-abc" in request.headers.get("cookie", "")
            assert request.headers.get("x-xsrf-token") == "tok-xyz"
            return httpx.Response(201, json={"name": "ESP32-TEST"})
        if request.method == "POST" and request.url.path == "/api/auth/logout":
            assert request.headers.get("x-xsrf-token") == "tok-xyz"
            return httpx.Response(200, json={"message": "Logged out"})
        return httpx.Response(404, json={"status": 404, "error": "Not Found", "message": "missing"})

    transport = httpx.MockTransport(handler)
    with ApiClient(base_url="http://localhost:8080", transport=transport) as client:
        info = client.login("admin", "secret")
        assert info["username"] == "admin"

    saved = load_session()
    assert saved is not None
    assert saved.jsessionid == "sess-abc"
    assert saved.xsrf_token == "tok-xyz"
    assert saved.username == "admin"

    # New client instance reloads persisted session + CSRF token automatically
    with ApiClient(base_url="http://localhost:8080", transport=transport) as client:
        me = client.whoami()
        assert me["role"] == "ROLE_ADMIN"
        resp = client.post("/api/chip-types", json={"name": "ESP32-TEST"})
        assert resp.status_code == 201
        client.logout()

    assert not get_session_path().exists()


def test_missing_csrf_token_is_fetched_automatically_before_mutation() -> None:
    calls: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append(f"{request.method} {request.url.path}")
        if request.url.path == "/api/auth/csrf":
            return httpx.Response(
                200,
                json={"headerName": "X-XSRF-TOKEN", "parameterName": "_csrf", "token": "fetched-1"},
                headers=[("Set-Cookie", "XSRF-TOKEN=fetched-1; Path=/")],
            )
        if request.method == "POST" and request.url.path == "/api/chip-types":
            assert request.headers.get("x-xsrf-token") == "fetched-1"
            return httpx.Response(201, json={"ok": True})
        return httpx.Response(500)

    transport = httpx.MockTransport(handler)
    with ApiClient(base_url="http://localhost:8080", transport=transport) as client:
        res = client.post("/api/chip-types", json={"name": "ESP32"})
        assert res.status_code == 201

    assert calls == ["GET /api/auth/csrf", "POST /api/chip-types"]


def test_session_not_sent_to_different_base_url() -> None:
    save_session(
        SessionData(
            base_url="http://server-a:8080",
            jsessionid="secret-a",
            xsrf_token="csrf-a",
            username="admin",
        )
    )

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.headers.get("cookie") is None
        return httpx.Response(
            401,
            json={
                "status": 401,
                "error": "Unauthorized",
                "message": "Authentication required",
                "path": "/api/auth/me",
            },
        )

    transport = httpx.MockTransport(handler)
    with ApiClient(base_url="http://server-b:8080", transport=transport) as client:
        with pytest.raises(ApiError) as exc_info:
            client.whoami()
    assert exc_info.value.status_code == 401
    assert "Authentication required" in exc_info.value.format_message()


def test_error_response_formats_validation_errors() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            400,
            json={
                "status": 400,
                "error": "Bad Request",
                "message": "Validation failed",
                "validationErrors": {"name": "must not be blank"},
            },
        )

    transport = httpx.MockTransport(handler)
    with ApiClient(base_url="http://localhost:8080", transport=transport) as client:
        with pytest.raises(ApiError) as exc_info:
            client.get("/api/devices")

    formatted = exc_info.value.format_message()
    assert "HTTP 400" in formatted
    assert "name: must not be blank" in formatted


def test_logout_clears_local_session_even_when_server_returns_401() -> None:
    save_session(
        SessionData(
            base_url="http://localhost:8080",
            jsessionid="stale",
            xsrf_token="tok",
            username="admin",
        )
    )

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(401, json={"status": 401, "error": "Unauthorized", "message": "Expired"})

    transport = httpx.MockTransport(handler)
    with ApiClient(base_url="http://localhost:8080", transport=transport) as client:
        client.logout()

    assert not get_session_path().exists()


def test_auth_cli_commands(monkeypatch: pytest.MonkeyPatch) -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/api/auth/login":
            return httpx.Response(
                200,
                json={"username": "admin", "role": "ROLE_ADMIN", "authenticated": True},
                headers=[
                    ("Set-Cookie", "JSESSIONID=cli-sess; Path=/; HttpOnly"),
                    ("Set-Cookie", "XSRF-TOKEN=cli-csrf; Path=/"),
                ],
            )
        if request.url.path == "/api/auth/me":
            return httpx.Response(
                200,
                json={"username": "admin", "role": "ROLE_ADMIN", "authenticated": True},
            )
        if request.url.path == "/api/auth/logout":
            assert request.headers.get("x-xsrf-token") == "cli-csrf"
            return httpx.Response(200, json={"message": "Logged out"})
        return httpx.Response(404)

    real_init = ApiClient.__init__

    def patched_init(self: ApiClient, *args: object, **kwargs: object) -> None:
        kwargs["transport"] = httpx.MockTransport(handler)
        real_init(self, *args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(ApiClient, "__init__", patched_init)

    login_res = runner.invoke(app, ["auth", "login", "-u", "admin", "-p", "secret"])
    assert login_res.exit_code == 0
    assert "admin" in login_res.stdout

    whoami_res = runner.invoke(app, ["auth", "whoami"])
    assert whoami_res.exit_code == 0
    assert "ROLE_ADMIN" in whoami_res.stdout

    logout_res = runner.invoke(app, ["auth", "logout"])
    assert logout_res.exit_code == 0
    assert not get_session_path().exists()


def test_relogin_replaces_stale_session_and_csrf_cookies() -> None:
    save_session(
        SessionData(
            base_url="http://localhost:8080",
            jsessionid="old-expired-session",
            xsrf_token="old-expired-csrf",
            username="admin",
            role="ROLE_ADMIN",
        )
    )

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/api/auth/login":
            assert request.headers.get("cookie") is None
            return httpx.Response(
                200,
                json={"username": "admin", "role": "ROLE_ADMIN", "authenticated": True},
                headers=[
                    ("Set-Cookie", "JSESSIONID=new-fresh-session; Path=/; HttpOnly"),
                    ("Set-Cookie", "XSRF-TOKEN=new-fresh-csrf; Path=/"),
                ],
            )
        return httpx.Response(404)

    with ApiClient(base_url="http://localhost:8080", transport=httpx.MockTransport(handler)) as client:
        client.login("admin", "secret")

    saved = load_session()
    assert saved is not None
    assert saved.jsessionid == "new-fresh-session"
    assert saved.xsrf_token == "new-fresh-csrf"


def test_version_flag() -> None:
    res = runner.invoke(app, ["--version"])
    assert res.exit_code == 0
    assert "ota-cli" in res.stdout
