"""Configuration and session persistence for the OTA CLI."""

from __future__ import annotations

import json
import os
import stat
from dataclasses import asdict, dataclass
from pathlib import Path
from urllib.parse import urlparse

DEFAULT_BASE_URL = "http://localhost:8080"


def get_config_dir() -> Path:
    """Return the config directory, honoring OTA_CLI_CONFIG_DIR when set."""
    override = os.environ.get("OTA_CLI_CONFIG_DIR")
    if override:
        return Path(override).expanduser()
    xdg = os.environ.get("XDG_CONFIG_HOME")
    if xdg:
        return Path(xdg).expanduser() / "ota-cli"
    return Path.home() / ".config" / "ota-cli"


def get_config_path() -> Path:
    return get_config_dir() / "config.json"


def get_session_path() -> Path:
    return get_config_dir() / "session.json"


def _ensure_config_dir() -> Path:
    cfg_dir = get_config_dir()
    cfg_dir.mkdir(parents=True, exist_ok=True)
    if os.name == "posix":
        os.chmod(cfg_dir, stat.S_IRWXU)  # 0700
    return cfg_dir


def normalize_base_url(url: str) -> str:
    """Validate and normalize a server base URL."""
    cleaned = url.strip().rstrip("/")
    parsed = urlparse(cleaned)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError(f"Invalid server URL '{url}'. Expected http:// or https:// URL.")
    return cleaned


@dataclass
class CliConfig:
    base_url: str = DEFAULT_BASE_URL


@dataclass
class SessionData:
    base_url: str
    jsessionid: str | None = None
    xsrf_token: str | None = None
    username: str | None = None
    role: str | None = None


def load_config() -> CliConfig:
    path = get_config_path()
    if not path.exists():
        return CliConfig()
    data = json.loads(path.read_text(encoding="utf-8"))
    base_url = data.get("base_url") or DEFAULT_BASE_URL
    return CliConfig(base_url=normalize_base_url(base_url))


def save_config(config: CliConfig) -> Path:
    normalized = CliConfig(base_url=normalize_base_url(config.base_url))
    _ensure_config_dir()
    path = get_config_path()
    path.write_text(json.dumps(asdict(normalized), indent=2) + "\n", encoding="utf-8")
    return path


def resolve_base_url(override: str | None = None) -> str:
    if override:
        return normalize_base_url(override)
    env_url = os.environ.get("OTA_BASE_URL")
    if env_url:
        return normalize_base_url(env_url)
    return load_config().base_url


def load_session() -> SessionData | None:
    path = get_session_path()
    if not path.exists():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError):
        return None
    base_url = data.get("base_url")
    if not base_url:
        return None
    return SessionData(
        base_url=normalize_base_url(base_url),
        jsessionid=data.get("jsessionid"),
        xsrf_token=data.get("xsrf_token"),
        username=data.get("username"),
        role=data.get("role"),
    )


def save_session(session: SessionData) -> Path:
    _ensure_config_dir()
    path = get_session_path()
    payload = json.dumps(asdict(session), indent=2) + "\n"
    if os.name == "posix":
        # Create/open with strict 0600 permissions before writing sensitive cookies.
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, stat.S_IRUSR | stat.S_IWUSR)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as handle:
                handle.write(payload)
        finally:
            if path.exists():
                os.chmod(path, stat.S_IRUSR | stat.S_IWUSR)
    else:
        path.write_text(payload, encoding="utf-8")
    return path


def clear_session() -> None:
    path = get_session_path()
    if path.exists():
        path.unlink()
