# ota-cli

Python CLI (Typer + httpx + Rich) for managing the ESP32 OTA Updates Backend.

## Setup

```bash
cd ota-cli
python3 -m venv .venv
.venv/bin/pip install -e ".[dev]"
```

## Usage

```bash
# Configure backend URL (defaults to http://localhost:8080)
ota config set-url http://localhost:8080
ota config show

# Authenticate (stores JSESSIONID + XSRF-TOKEN in ~/.config/ota-cli/session.json with mode 0600)
ota auth login
ota auth whoami
ota auth logout
```

You can also override the server URL per command with `--url` or via the `OTA_BASE_URL` environment variable, and override the config directory with `OTA_CLI_CONFIG_DIR`.

## Tests

```bash
.venv/bin/pytest
```
