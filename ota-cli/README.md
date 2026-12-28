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

# Chip types, groups, devices, and pairing
ota chip-types list
ota chip-types create --name ESP32-C6 --flash-size 4194304 --description "WiFi 6"

ota groups list
ota groups create --name lab-bench --description "Lab devices"
ota groups devices <group-id>

ota devices list                      # API keys masked by default
ota devices list --show-key --json    # Reveal API keys as JSON
ota devices create --name sensor-01 --mac AA:BB:CC:DD:EE:FF --chip-type NodeMCU-32S --group lab-bench
ota devices get <device-id> --hide-key
ota devices add-group <device-id> lab-bench
ota devices remove-group <device-id> lab-bench

ota pairing initiate --name new-node --chip-type NodeMCU-32S --group lab-bench --ttl-minutes 15
ota pairing list
ota pairing get <temp-id>
ota pairing cancel <temp-id>

# Firmware, assignments, and update history
ota firmware upload ./firmware.bin --version 1.2.0 --chip-type NodeMCU-32S --signature <sig> --description "Release"
ota firmware list --chip-type NodeMCU-32S
ota firmware get <firmware-id>

ota assignments create --firmware-id <firmware-id> --group lab-bench
ota assignments create --firmware-id <firmware-id> --group lab-bench --confirm-override --confirm-uncovered-boards
ota assignments list --group lab-bench
ota assignments cancel <assignment-id>

ota history list --assignment-id <assignment-id>
ota history outcome <assignment-id>
ota history retry <assignment-id>
ota history settle <assignment-id> --action LEAVE_AS_IS
```

Read, create, and update commands accept `--json` for raw JSON output; destructive commands prompt unless `--yes` is passed. You can also override the server URL per command with `--url` or via the `OTA_BASE_URL` environment variable, and override the config directory with `OTA_CLI_CONFIG_DIR`.

For the full command reference (all arguments, flags, endpoints, conflict handling, and examples), see [CLI_COMMANDS.md](../CLI_COMMANDS.md).

## Tests

```bash
.venv/bin/pytest
```
