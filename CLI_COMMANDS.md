# OTA CLI Command Reference

Complete reference for the `ota` command-line client ([ota-cli/](file:///mnt/shared-drive/programming/iot/otaUpdatePjt/ota-cli/)), built with Python, Typer, `httpx`, and Rich.

> **Maintenance Rule:** Whenever a new CLI command group, subcommand, flag, or behavioral change is added to `ota-cli/`, update this document in the same change.

---

## Setup & Running

```bash
cd ota-cli
python3 -m venv .venv
.venv/bin/pip install -e ".[dev]"

# Verify installation
.venv/bin/ota --version
.venv/bin/ota --help
```

To invoke `ota` directly without the `.venv/bin/` prefix, activate the environment (`source ota-cli/.venv/bin/activate`) or add it to your `PATH`.

---

## Global Concepts

### Root Options
| Option | Purpose |
|---|---|
| `--version`, `-V` | Print the installed `ota-cli` version and exit. |
| `--help` | Display help for the root app or any command group/subcommand. |
| `--install-completion` / `--show-completion` | Install or display shell tab-completion scripts. |

### Common Command Options
- `--url <base-url>`: Override the backend base URL for a single invocation (most network commands).
- `--json`: Print raw pretty-printed JSON instead of Rich tables/panels (read, create, update, cancel, outcome, retry, settle, and `409 Conflict` responses). Suitable for piping to `jq`.
- `--yes`, `-y`: Skip the interactive confirmation prompt on destructive/state-changing commands (`delete`, `cancel`, `retry`, `settle`).

### Environment Variables & Local Files
| Item | Default | Purpose |
|---|---|---|
| `OTA_BASE_URL` | *(unset)* | Overrides `config.json` server URL when `--url` is not passed. |
| `OTA_CLI_CONFIG_DIR` | `$XDG_CONFIG_HOME/ota-cli` or `~/.config/ota-cli` | Overrides where config and session files are stored. |
| `config.json` | `<config-dir>/config.json` | Stores the default backend `base_url` (`http://localhost:8080` if unset). |
| `session.json` | `<config-dir>/session.json` | Stores `JSESSIONID`, `XSRF-TOKEN`, `base_url`, `username`, and `role` with strict `0600` permissions on POSIX. |

### Authentication & CSRF Behavior
- **URL-scoped sessions:** Saved cookies are only sent when the target `base_url` matches `session.json`.
- **Automatic CSRF handling:** On mutating requests (`POST`, `PUT`, `PATCH`, `DELETE`), `ApiClient` automatically sends the `X-XSRF-TOKEN` header matching the stored `XSRF-TOKEN` cookie. If no token is stored yet, it automatically calls `GET /api/auth/csrf` first.
- **Name-or-UUID resolution:** Flags named `--chip-type` and `--group` (as well as the `<group>` argument on `devices add-group`/`remove-group`) accept either a UUID or a name (exact match, case-insensitive fallback), resolving via `GET /api/chip-types` or `GET /api/device-groups`.
- **Error formatting:** Non-2xx backend responses are parsed from the `ErrorResponse` JSON envelope (`HTTP <status> (<error>): <message>`, plus field-level validation errors) and exit with code `1`.

---

## Quick Overview

| Command Group | Purpose | Backend Base Path |
|---|---|---|
| `ota config` | Configure default backend URL and inspect local CLI/session state | *(local only)* |
| `ota auth` | Log in, inspect current admin user, and log out | `/api/auth` |
| `ota chip-types` | Manage supported ESP32 board variants and flash limits | `/api/chip-types` |
| `ota groups` | Manage logical and auto-created board device groups | `/api/device-groups` |
| `ota devices` | Register, inspect, update, group, and delete ESP32 devices | `/api/devices` |
| `ota pairing` | Initiate, poll, list, and cancel short-lived pairing sessions | `/api/pairing` |
| `ota firmware` | Upload signed `.bin` firmware (or sign locally with `--sign-key`) and manage metadata | `/api/firmware` |
| `ota signing` | Generate offline ECDSA P-256 keys and sign/verify firmware locally | *(local only)* |
| `ota assignments` | Schedule, inspect, and cancel device/group OTA rollouts | `/api/update-assignments` |
| `ota history` | Inspect update audit logs, rollout outcomes, retries, and settlement | `/api/update-history` |

---

## 1. `ota config` — Local Configuration

Manages the default server URL and displays active session status locally.

### `ota config set-url <url>`
- **Purpose:** Validate and persist the default OTA backend base URL in `config.json`.
- **Arguments:** `<url>` — Must start with `http://` or `https://`; trailing slashes are stripped.
- **Example:**
  ```bash
  ota config set-url http://192.168.1.9:8080
  ```

### `ota config show`
- **Purpose:** Display config directory, active server URL, login state, username/role, and whether a CSRF token is stored. Raw cookie values are never printed.
- **Example:**
  ```bash
  ota config show
  ```

---

## 2. `ota auth` — Session Authentication

Authenticates admin users via `JSESSIONID` session cookie and `XSRF-TOKEN` CSRF cookie.

### `ota auth login`
- **Purpose:** Sign in against `POST /api/auth/login` and persist the session and CSRF cookies in `session.json` (`0600`).
- **Options:**
  - `--username`, `-u <text>` — Admin username (prompted if omitted).
  - `--password`, `-p <text>` — Admin password (hidden prompt if omitted).
  - `--url <base-url>` — Override backend base URL.
- **Example:**
  ```bash
  ota auth login
  ota auth login -u admin
  ```

### `ota auth whoami`
- **Purpose:** Call `GET /api/auth/me` to verify the active session and print the authenticated username and role.
- **Options:** `--url <base-url>`
- **Example:**
  ```bash
  ota auth whoami
  ```

### `ota auth logout`
- **Purpose:** Call `POST /api/auth/logout` (with `X-XSRF-TOKEN`) to invalidate the server session and always delete the local `session.json` file (even if the server session has already expired with `401`/`403`).
- **Options:** `--url <base-url>`
- **Example:**
  ```bash
  ota auth logout
  ```

---

## 3. `ota chip-types` — Supported Hardware Boards

Manages chip type records (`/api/chip-types`), including flash size limits used to validate firmware uploads.

### `ota chip-types list`
- **Purpose:** List all registered chip types with flash sizes and device counts (`GET /api/chip-types`).
- **Options:** `--json`, `--url`

### `ota chip-types get <chip-type-id>`
- **Purpose:** Show full details for one chip type by UUID (`GET /api/chip-types/{id}`).
- **Options:** `--json`, `--url`

### `ota chip-types create`
- **Purpose:** Register a new chip type (`POST /api/chip-types`). The backend also auto-creates a matching device group.
- **Options:**
  - `--name`, `-n <text>` *(required)* — Chip type name (max 50 chars).
  - `--flash-size <bytes>` *(required)* — Positive integer flash size in bytes (e.g., `4194304` for 4 MB).
  - `--description`, `-d <text>` — Optional description.
  - `--json`, `--url`
- **Example:**
  ```bash
  ota chip-types create --name ESP32-C6 --flash-size 4194304 --description "WiFi 6 board"
  ```

### `ota chip-types update <chip-type-id>`
- **Purpose:** Update a chip type's description and/or flash size (`PUT /api/chip-types/{id}`). At least one option is required.
- **Options:** `--description`/`-d`, `--flash-size`, `--json`, `--url`

### `ota chip-types delete <chip-type-id>`
- **Purpose:** Delete an unattached chip type (`DELETE /api/chip-types/{id}`). Backend blocks deletion if devices or firmware reference it.
- **Options:** `--yes`/`-y`, `--url`

---

## 4. `ota groups` — Device Groups

Manages logical and auto-created board device groups (`/api/device-groups`).

### `ota groups list`
- **Purpose:** List all device groups with member counts (`GET /api/device-groups`).
- **Options:** `--json`, `--url`

### `ota groups get <group-id>`
- **Purpose:** Show details for one device group by UUID (`GET /api/device-groups/{id}`).
- **Options:** `--json`, `--url`

### `ota groups devices <group-id>`
- **Purpose:** List devices belonging to a group (`GET /api/device-groups/{id}/devices`). API keys are masked by default.
- **Options:**
  - `--show-key` — Reveal full device API keys (table and `--json`).
  - `--json`, `--url`
- **Example:**
  ```bash
  ota groups devices <group-id>
  ota groups devices <group-id> --show-key --json
  ```

### `ota groups create`
- **Purpose:** Create a new device group (`POST /api/device-groups`).
- **Options:** `--name`/`-n <text>` *(required)*, `--description`/`-d <text>`, `--json`, `--url`
- **Example:**
  ```bash
  ota groups create --name lab-bench --description "Lab test devices"
  ```

### `ota groups update <group-id>`
- **Purpose:** Update a group's name and/or description (`PUT /api/device-groups/{id}`). At least one option is required.
- **Options:** `--name`/`-n`, `--description`/`-d`, `--json`, `--url`

### `ota groups delete <group-id>`
- **Purpose:** Delete a device group (`DELETE /api/device-groups/{id}`). Blocked by the backend if `PENDING` or `IN_PROGRESS` assignments exist.
- **Options:** `--yes`/`-y`, `--url`

---

## 5. `ota devices` — Registered ESP32 Devices

Manages ESP32 device records, API keys, and group memberships (`/api/devices`).

> **API Key Visibility:** `list` (and `groups devices`) mask API keys by default (`abcd...wxyz`) unless `--show-key` is passed. `get`, `by-mac`, `by-api-key`, and `create` show the full key by default (`get`/`by-mac`/`by-api-key` accept `--hide-key` to mask it).

### `ota devices list`
- **Purpose:** List all registered devices (`GET /api/devices`).
- **Options:** `--show-key`, `--json`, `--url`

### `ota devices get <device-id>`
- **Purpose:** Show full details for a single device by UUID (`GET /api/devices/{id}`).
- **Options:** `--show-key/--hide-key` (default: `--show-key`), `--json`, `--url`

### `ota devices by-mac <mac>`
- **Purpose:** Look up a device by MAC address (`GET /api/devices/by-mac/{mac}`).
- **Options:** `--show-key/--hide-key` (default: `--show-key`), `--json`, `--url`

### `ota devices by-api-key <api-key>`
- **Purpose:** Look up a device by its API key (`GET /api/devices/by-api-key/{apiKey}`).
- **Options:** `--show-key/--hide-key` (default: `--show-key`), `--json`, `--url`

### `ota devices create`
- **Purpose:** Manually register a device and display its generated API key (`POST /api/devices`).
- **Options:**
  - `--name`, `-n <text>` *(required)* — Device name.
  - `--mac <mac>` *(required)* — MAC address (`XX:XX:XX:XX:XX:XX` or `XX-XX-XX-XX-XX-XX`).
  - `--chip-type <name-or-uuid>` *(required)* — Chip type name or UUID.
  - `--group`, `-g <name-or-uuid>` — Group name or UUID (repeatable).
  - `--json`, `--url`
- **Example:**
  ```bash
  ota devices create --name sensor-01 --mac AA:BB:CC:DD:EE:FF --chip-type NodeMCU-32S --group lab-bench
  ```

### `ota devices update <device-id>`
- **Purpose:** Update a device's name and/or status (`PUT /api/devices/{id}`). At least one option is required.
- **Options:** `--name`/`-n`, `--status` (uppercased automatically, e.g., `ACTIVE`, `INACTIVE`), `--show-key`, `--json`, `--url`

### `ota devices add-group <device-id> <group>`
- **Purpose:** Add a device to a group (`POST /api/devices/{deviceId}/groups/{groupId}`). `<group>` accepts a name or UUID.
- **Options:** `--json`, `--url`
- **Example:**
  ```bash
  ota devices add-group <device-id> lab-bench
  ```

### `ota devices remove-group <device-id> <group>`
- **Purpose:** Remove a device from a group (`DELETE /api/devices/{deviceId}/groups/{groupId}`). `<group>` accepts a name or UUID.
- **Options:** `--json`, `--url`

### `ota devices delete <device-id>`
- **Purpose:** Delete a device (`DELETE /api/devices/{id}`). Blocked by the backend if active assignments exist.
- **Options:** `--yes`/`-y`, `--url`

---

## 6. `ota pairing` — Device Pairing Sessions

Manages short-lived 8-character uppercase alphanumeric pairing sessions (`/api/pairing`). Devices claim a session via `POST /api/pairing/claim` to receive their `deviceId`, `apiKey`, and MQTT broker details.

### `ota pairing initiate`
- **Purpose:** Create a new pairing session and print its 8-character `tempId` (`POST /api/pairing/initiate`).
- **Options:**
  - `--name`, `-n <text>` *(required)* — Planned device name (sent as `name` to backend).
  - `--chip-type <name-or-uuid>` *(required)* — Chip type name or UUID.
  - `--group`, `-g <name-or-uuid>` — Additional group name or UUID (repeatable; matching board group is auto-enrolled by the backend).
  - `--ttl-minutes <1-60>` — Session expiration TTL in minutes (defaults to server default of 10 min).
  - `--json`, `--url`
- **Example:**
  ```bash
  ota pairing initiate --name new-node --chip-type NodeMCU-32S --group lab-bench --ttl-minutes 15
  ```

### `ota pairing list`
- **Purpose:** List all pairing sessions, newest first (`GET /api/pairing`).
- **Options:** `--json`, `--url`

### `ota pairing get <temp-id>`
- **Purpose:** Poll the status and claimed device info of a pairing session (`GET /api/pairing/{tempId}`).
- **Options:** `--json`, `--url`

### `ota pairing cancel <temp-id>`
- **Purpose:** Cancel a `PENDING` pairing session (`DELETE /api/pairing/{tempId}`).
- **Options:** `--yes`/`-y`, `--json`, `--url`

---

## 7. `ota firmware` — Firmware Binaries

Uploads signed `.bin` firmware images and manages metadata (`/api/firmware`).

### `ota firmware upload <file>`
- **Purpose:** Upload a signed `.bin` firmware binary via `multipart/form-data` (`POST /api/firmware/upload`). Validates locally that `<file>` exists, is a regular file, and ends with `.bin` before uploading. Requires **exactly one** of `--signature` or `--sign-key`.
- **Arguments:** `<file>` — Path to the `.bin` binary.
- **Options:**
  - `--version`, `-v <text>` *(required)* — Firmware version (e.g., `1.2.0`).
  - `--chip-type <name-or-uuid>` *(required)* — Target chip type name or UUID.
  - `--signature`, `-s <text>` — Pre-computed Base64-encoded ECDSA P-256 DER signature (mutually exclusive with `--sign-key`).
  - `--sign-key`, `-k <path>` — Path to local ECDSA P-256 private key PEM to sign offline before uploading (private key never leaves your machine).
  - `--description`, `-d <text>` — Optional release notes.
  - `--generic` — Mark image as generic for the chip type.
  - `--json`, `--url`
- **Example:**
  ```bash
  ota firmware upload ./firmware.bin --version 1.2.0 --chip-type NodeMCU-32S --sign-key ./signing-keys/firmware_private.pem --description "Signed release"
  ota firmware upload ./firmware.bin --version 1.2.0 --chip-type NodeMCU-32S --signature <base64-der-sig>
  ```

### `ota firmware list`
- **Purpose:** List firmware images (`GET /api/firmware`, `/by-chip-type/{id}`, or `/by-version/{version}`). Pass at most one filter.
- **Options:** `--chip-type <name-or-uuid>`, `--version`/`-v <text>`, `--json`, `--url`

### `ota firmware get <firmware-id>`
- **Purpose:** Show full details (SHA-256 checksum, signature, size, generic flag, timestamps) for one firmware image (`GET /api/firmware/{id}`).
- **Options:** `--json`, `--url`

### `ota firmware update <firmware-id>`
- **Purpose:** Update firmware description and/or generic flag (`PUT /api/firmware/{id}`). At least one option is required.
- **Options:** `--description`/`-d`, `--generic/--no-generic`, `--json`, `--url`

### `ota firmware delete <firmware-id>`
- **Purpose:** Delete an unreferenced firmware image (`DELETE /api/firmware/{id}`).
- **Options:** `--yes`/`-y`, `--url`

---

## 8. `ota assignments` — OTA Rollout Scheduling

Schedules, inspects, and cancels device or group update assignments (`/api/update-assignments`).

### `ota assignments create`
- **Purpose:** Schedule an OTA rollout for **exactly one** device or group (`POST /api/update-assignments`).
- **Options:**
  - `--firmware-id <uuid>` *(required)* — Firmware image UUID.
  - `--device-id <uuid>` — Target a single device (mutually exclusive with `--group`).
  - `--group`, `-g <name-or-uuid>` — Target a group by name or UUID (mutually exclusive with `--device-id`).
  - `--confirm-override` — Replace conflicting `PENDING` assignments named in a prior `409` report.
  - `--confirm-uncovered-boards` — Proceed with a group rollout while skipping members whose chip type has no matching firmware.
  - `--abandon-previous` — Allow a new `STARTED` report to close an interrupted open history session as `FAILED`.
  - `--json`, `--url`
- **Conflict Handling (`HTTP 409`):** When the backend rejects an assignment due to busy active assignments or uncovered group members, the CLI exits with code `1` and prints the **full conflict report**:
  - Conflict message, `overridePossible`, and `compatibleDeviceCount`.
  - Table of `busyAssignments` (device, chip type, assignment ID, status, firmware, source).
  - Table of `uncoveredDevices` (device, chip type).
  - `requiredConfirmations` and the exact re-run flags (`--confirm-override` and/or `--confirm-uncovered-boards`) when override is possible.
  - Pass `--json` to emit the raw conflict JSON instead of tables.
- **Example:**
  ```bash
  ota assignments create --firmware-id <fw-id> --group lab-bench
  ota assignments create --firmware-id <fw-id> --group lab-bench --confirm-override --confirm-uncovered-boards
  ```

### `ota assignments list`
- **Purpose:** List update assignments (`GET /api/update-assignments`, `/by-group/{id}`, or `/by-device/{id}`). Pass at most one filter.
- **Options:** `--group`/`-g <name-or-uuid>`, `--device-id <uuid>`, `--json`, `--url`

### `ota assignments get <assignment-id>`
- **Purpose:** Show details for one update assignment (`GET /api/update-assignments/{id}`).
- **Options:** `--json`, `--url`

### `ota assignments cancel <assignment-id>`
- **Purpose:** Cancel a `PENDING` update assignment (`DELETE /api/update-assignments/{id}`). The row is retained with status `CANCELLED`. `IN_PROGRESS` cancellations are rejected by the backend.
- **Options:** `--yes`/`-y`, `--json`, `--url`

---

## 9. `ota history` — Audit Logs, Outcomes, Retry & Settle

Inspects update progression logs, per-device rollout outcomes, and recovery actions (`/api/update-history`).

### `ota history list`
- **Purpose:** List update history entries (`GET /api/update-history`, `/device/{id}`, or `/assignment/{id}`). Pass at most one filter.
- **Options:** `--device-id <uuid>`, `--assignment-id <uuid>`, `--json`, `--url`

### `ota history get <history-id>`
- **Purpose:** Show details for a single update history record (`GET /api/update-history/{id}`).
- **Options:** `--json`, `--url`

### `ota history outcome <assignment-id>`
- **Purpose:** Show the frozen-target rollout summary (`expectedCount`, `succeededCount`, `failedCount`, `rolledBackCount`, `notReportedCount`, available `options`) and per-device outcomes (`GET /api/update-history/assignment/{id}/outcome`).
- **Options:** `--json`, `--url`
- **Example:**
  ```bash
  ota history outcome <assignment-id>
  ```

### `ota history retry <assignment-id>`
- **Purpose:** Re-notify failed/non-succeeded devices for an assignment (`POST /api/update-history/assignment/{id}/retry`) and display the updated outcome.
- **Options:** `--yes`/`-y`, `--json`, `--url`

### `ota history settle <assignment-id>`
- **Purpose:** Settle a `PARTIALLY_COMPLETED` assignment (`POST /api/update-history/assignment/{id}/settle?action=...`) and display the updated outcome.
- **Options:**
  - `--action <text>` — Settlement action (default: `LEAVE_AS_IS`; uppercased automatically). Typical options returned by the backend: `RETRY_FAILED`, `LEAVE_AS_IS`, `UPDATE_INDIVIDUALLY`.
  - `--yes`/`-y`, `--json`, `--url`
- **Example:**
  ```bash
  ota history settle <assignment-id> --action LEAVE_AS_IS
  ```

---

## 10. `ota signing` — Offline ECDSA P-256 Firmware Signing

All signing commands run strictly locally/offline — private keys never leave your machine and are never sent to the backend.

### `ota signing keygen`
- **Purpose:** Generate an ECDSA P-256 (`secp256r1`) keypair (`<prefix>_private.pem` with mode `0600`, `<prefix>_public.pem`, and optionally `signing_public_key.h` for `esp32-firmware/include/`).
- **Options:**
  - `--out-dir`, `-o <dir>` — Output directory (default: `./signing-keys`).
  - `--prefix <text>` — Filename prefix for PEM files (default: `firmware`).
  - `--header / --no-header` — Also emit `signing_public_key.h` (default: `--header`).
  - `--force` — Overwrite existing key files.
- **Example:**
  ```bash
  ota signing keygen --out-dir ./signing-keys
  ```

### `ota signing sign <file>`
- **Purpose:** Sign a `.bin` firmware file with ECDSA P-256 + SHA-256 locally and print the single-line Base64 ASN.1 DER signature (pipe-friendly).
- **Arguments:** `<file>` — Path to the firmware binary.
- **Options:** `--key`, `-k <private.pem>` *(required)*
- **Example:**
  ```bash
  SIG=$(ota signing sign ./firmware.bin --key ./signing-keys/firmware_private.pem)
  ```

### `ota signing verify <file>`
- **Purpose:** Verify a firmware file's Base64 ECDSA P-256 signature locally against a public key PEM. Exits `0` on valid, `1` on invalid.
- **Arguments:** `<file>` — Path to the firmware binary.
- **Options:** `--signature`/`-s <base64>` *(required)*, `--public-key`/`-p <public.pem>` *(required)*
- **Example:**
  ```bash
  ota signing verify ./firmware.bin --signature "$SIG" --public-key ./signing-keys/firmware_public.pem
  ```

---

## Changelog
- **2026-12-31:** Added `ota signing {keygen,sign,verify}` for offline ECDSA P-256 + SHA-256 signing and added `--sign-key` (mutually exclusive with `--signature`) to `ota firmware upload` (Stage 32).
- **2026-12-29:** Initial reference covering all 9 command groups implemented across Stages 28–30 (`config`, `auth`, `chip-types`, `groups`, `devices`, `pairing`, `firmware`, `assignments`, `history`).
