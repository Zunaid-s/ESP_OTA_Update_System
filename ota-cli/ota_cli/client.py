"""HTTP client wrapper handling JSESSIONID cookies and XSRF-TOKEN CSRF protection."""

from __future__ import annotations

from typing import Any

import httpx

from ota_cli.config import (
    SessionData,
    clear_session,
    load_session,
    resolve_base_url,
    save_session,
)

MUTATING_METHODS = {"POST", "PUT", "PATCH", "DELETE"}


class ApiError(Exception):
    """Structured error raised for failed OTA backend requests."""

    def __init__(
        self,
        status_code: int,
        error: str,
        message: str,
        path: str | None = None,
        validation_errors: dict[str, str] | None = None,
        payload: dict[str, Any] | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.error = error
        self.message = message
        self.path = path
        self.validation_errors = validation_errors or {}
        self.payload = payload

    def format_message(self) -> str:
        prefix = f"HTTP {self.status_code}" if self.status_code else "Network error"
        parts = [f"{prefix} ({self.error}): {self.message}"]
        for field, detail in self.validation_errors.items():
            parts.append(f"  - {field}: {detail}")
        return "\n".join(parts)


class ApiClient:
    """Synchronous HTTP client for the OTA Updates Backend."""

    def __init__(
        self,
        base_url: str | None = None,
        *,
        transport: httpx.BaseTransport | None = None,
        timeout: float = 30.0,
        persist_session: bool = True,
    ) -> None:
        self.base_url = resolve_base_url(base_url)
        self.persist_session = persist_session
        self._session: SessionData | None = None

        cookies = httpx.Cookies()
        if persist_session:
            saved = load_session()
            # Only attach cookies saved for the exact same server base URL.
            if saved and saved.base_url == self.base_url:
                self._session = saved
                if saved.jsessionid:
                    cookies.set("JSESSIONID", saved.jsessionid)
                if saved.xsrf_token:
                    cookies.set("XSRF-TOKEN", saved.xsrf_token)

        self._client = httpx.Client(
            base_url=self.base_url,
            cookies=cookies,
            timeout=timeout,
            transport=transport,
            headers={"Accept": "application/json"},
        )

    def __enter__(self) -> ApiClient:
        return self

    def __exit__(self, *args: object) -> None:
        self.close()

    def close(self) -> None:
        self._client.close()

    @property
    def session(self) -> SessionData | None:
        return self._session

    def _current_cookie(self, name: str) -> str | None:
        # Iterate in reverse so a freshly set cookie overrides any older duplicate.
        for cookie in reversed(list(self._client.cookies.jar)):
            if cookie.name == name and cookie.value:
                return cookie.value
        return None

    def _sync_session(
        self,
        *,
        username: str | None = None,
        role: str | None = None,
        force_save: bool = False,
    ) -> None:
        jsessionid = self._current_cookie("JSESSIONID")
        xsrf_token = self._current_cookie("XSRF-TOKEN")
        existing = self._session

        resolved_user = username if username is not None else (existing.username if existing else None)
        resolved_role = role if role is not None else (existing.role if existing else None)

        if not (jsessionid or xsrf_token or force_save):
            return

        updated = SessionData(
            base_url=self.base_url,
            jsessionid=jsessionid if jsessionid is not None else (existing.jsessionid if existing else None),
            xsrf_token=xsrf_token if xsrf_token is not None else (existing.xsrf_token if existing else None),
            username=resolved_user,
            role=resolved_role,
        )
        self._session = updated
        if self.persist_session:
            save_session(updated)

    def _parse_error(self, response: httpx.Response) -> ApiError:
        try:
            body = response.json()
        except ValueError:
            text = response.text.strip() or response.reason_phrase or "Request failed"
            return ApiError(response.status_code, response.reason_phrase or "Error", text)

        if isinstance(body, dict):
            return ApiError(
                status_code=int(body.get("status", response.status_code)),
                error=str(body.get("error") or response.reason_phrase or "Error"),
                message=str(body.get("message") or response.reason_phrase or "Request failed"),
                path=body.get("path"),
                validation_errors=body.get("validationErrors") or {},
                payload=body,
            )
        return ApiError(response.status_code, response.reason_phrase or "Error", str(body))

    def fetch_csrf(self) -> str:
        """Fetch a fresh XSRF-TOKEN cookie from GET /api/auth/csrf."""
        response = self.request("GET", "/api/auth/csrf", include_csrf=False)
        token = self._current_cookie("XSRF-TOKEN")
        if not token and isinstance(response.json(), dict):
            token = response.json().get("token")
            if token:
                self._client.cookies.set("XSRF-TOKEN", token)
        if not token:
            raise ApiError(0, "CSRF Error", "Server did not return an XSRF-TOKEN cookie.")
        self._sync_session()
        return token

    def request(
        self,
        method: str,
        path: str,
        *,
        json: Any = None,
        data: dict[str, Any] | None = None,
        files: Any = None,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        include_csrf: bool = True,
    ) -> httpx.Response:
        upper_method = method.upper()
        req_headers = dict(headers or {})

        if include_csrf and upper_method in MUTATING_METHODS:
            xsrf_token = self._current_cookie("XSRF-TOKEN") or (
                self._session.xsrf_token if self._session else None
            )
            if not xsrf_token:
                xsrf_token = self.fetch_csrf()
            req_headers.setdefault("X-XSRF-TOKEN", xsrf_token)

        try:
            response = self._client.request(
                upper_method,
                path,
                json=json,
                data=data,
                files=files,
                params=params,
                headers=req_headers,
            )
        except httpx.RequestError as exc:
            raise ApiError(0, "Connection Error", f"Could not reach {self.base_url}: {exc}") from exc

        if response.status_code >= 400:
            raise self._parse_error(response)

        self._sync_session()
        return response

    def get(self, path: str, *, params: dict[str, Any] | None = None) -> httpx.Response:
        return self.request("GET", path, params=params)

    def post(
        self,
        path: str,
        *,
        json: Any = None,
        data: dict[str, Any] | None = None,
        files: Any = None,
        params: dict[str, Any] | None = None,
        include_csrf: bool = True,
    ) -> httpx.Response:
        return self.request(
            "POST",
            path,
            json=json,
            data=data,
            files=files,
            params=params,
            include_csrf=include_csrf,
        )

    def put(self, path: str, *, json: Any = None) -> httpx.Response:
        return self.request("PUT", path, json=json)

    def patch(self, path: str, *, json: Any = None) -> httpx.Response:
        return self.request("PATCH", path, json=json)

    def delete(self, path: str) -> httpx.Response:
        return self.request("DELETE", path)

    def login(self, username: str, password: str) -> dict[str, Any]:
        """Authenticate against POST /api/auth/login and persist session + CSRF cookies."""
        # Clear any stale cookies from a prior session before authenticating again.
        self._client.cookies.clear()
        self._session = None
        response = self.post(
            "/api/auth/login",
            json={"username": username, "password": password},
            include_csrf=False,
        )
        data = response.json()
        self._sync_session(
            username=data.get("username", username),
            role=data.get("role"),
            force_save=True,
        )
        return data

    def whoami(self) -> dict[str, Any]:
        """Fetch current authenticated admin profile via GET /api/auth/me."""
        response = self.get("/api/auth/me")
        data = response.json()
        self._sync_session(username=data.get("username"), role=data.get("role"))
        return data

    def logout(self) -> None:
        """Invalidate the server session and always delete the local session file."""
        try:
            self.post("/api/auth/logout")
        except ApiError as exc:
            # If the server session is already gone, still clear local state cleanly.
            if exc.status_code not in (401, 403):
                raise
        finally:
            self._session = None
            self._client.cookies.clear()
            if self.persist_session:
                clear_session()
