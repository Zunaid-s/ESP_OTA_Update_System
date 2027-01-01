# Getting Started — ESP32 OTA Update System

A beginner-friendly, step-by-step guide to setting up, running, and using the **ESP32 OTA Update System** from scratch — even if it is your first time working with Spring Boot, MQTT, Docker, or PlatformIO.

---

## What Does This Project Do?

Normally, to update code on an ESP32 board, you have to plug it into your computer with a USB cable. With **Over-The-Air (OTA) updates**, you upload a compiled `.bin` firmware file once to a central server, and your ESP32 boards download, verify, flash, and reboot into the new version **automatically over Wi-Fi**.

### How the Pieces Fit Together

```mermaid
flowchart LR
    Admin["You (ota CLI / Swagger UI)"] -->|"HTTP + Session Cookie + CSRF"| Backend["Spring Boot Backend (:8080)"]
    Backend -->|"Stores devices, firmware metadata, history"| DB[("PostgreSQL (:5432)")]
    Backend -->|"Saves .bin files"| Storage["firmware-storage/"]
    Backend -->|"Sends update alerts (ota/{id}/notify)"| MQTT["Mosquitto MQTT Broker (:1883)"]
    MQTT -->|"Delivers alert"| ESP32["ESP32 NodeMCU-32S"]
    ESP32 -->|"Downloads .bin (X-Device-Api-Key)"| Backend
    ESP32 -->|"Reports progress & heartbeat"| MQTT
    MQTT -->|"Forwards progress & status"| Backend
```

| Folder | What It Is |
|---|---|
| `OTA_Updates_Backend/` | Java Spring Boot server (REST API, database migrations, MQTT, WebSocket, Swagger UI) |
| `esp32-firmware/` | PlatformIO C++/Arduino project running on your ESP32 NodeMCU-32S |
| `ota-cli/` | Python command-line tool (`ota`) you use to manage devices, upload firmware, and push updates |
| `mosquitto/` | Configuration for the Eclipse Mosquitto MQTT message broker |
| `docker-compose.yml` | Runs PostgreSQL and Mosquitto together in Docker containers |

---

## Prerequisites

Install these tools on your computer before starting:

| Tool | Version | Why You Need It |
|---|---|---|
| **Docker & Docker Compose** | Recent | Runs PostgreSQL (database) and Mosquitto (MQTT broker) |
| **Java JDK** | **JDK 25** (recommended) | Runs the Spring Boot backend (JDK 27 currently breaks Lombok compilation) |
| **Python** | **3.11+** (with `venv`) | Runs the `ota` CLI tool |
| **PlatformIO CLI (`pio`)** | Latest | Compiles and flashes the ESP32 firmware |
| **Hardware** | NodeMCU-32S + USB data cable | The ESP32 device you want to update over Wi-Fi |

> **Tip:** Make sure your USB cable is a **data** cable (not charge-only). On Linux, plugged-in ESP32 boards usually appear as `/dev/ttyUSB0` or `/dev/ttyACM0`.

---

## Part 1: First-Time Setup

### Step 1: Start PostgreSQL and Mosquitto

From the root folder of this repository:

```bash
docker compose up -d postgres mosquitto
```

Now configure the MQTT broker password file (Mosquitto requires username/password login because `allow_anonymous false` is set in `mosquitto/config/mosquitto.conf`):

```bash
# Create the password file inside the container (replace credentials as desired)
docker exec -it ota-mosquitto mosquitto_passwd -c -b /mosquitto/config/passwd ota_user ota_password

# Fix file ownership so the Mosquitto user (UID 1883) can read it inside the container
sudo chown 1883:1883 mosquitto/config/passwd
sudo chmod 0700 mosquitto/config/passwd

# Restart Mosquitto to load the password file
docker compose restart mosquitto
```

Check both containers are running:

```bash
docker compose ps
```

> **Note:** On first startup, `OTA_Updates_Backend` automatically creates the database tables using Flyway and seeds 5 board types (`NodeMCU-32S`, `ESP32-s3`, `ESP32-S3-SuperMini`, `ESP32-C3`, `ESP32-C3-SuperMini`), their matching device groups, and the default admin user (`admin` / `admin123`).

---

### Step 2: Find Your Computer's Wi-Fi (LAN) IP Address

Your ESP32 connects over Wi-Fi, so it **cannot** use `localhost` or `127.0.0.1` — to the ESP32, `localhost` means *the ESP32 itself*. You need your computer's local network IP (something like `192.168.1.9`).

- **Linux:**
  ```bash
  ip -4 addr show
  ```
  Look for your active Wi-Fi interface (e.g., `wlan0` or `wlp...`) and copy the `inet` address (without `/24`).
- **macOS:** `ipconfig getifaddr en0`
- **Windows:** `ipconfig` (look for `IPv4 Address` under your Wi-Fi adapter)

Keep your computer and ESP32 on the **same Wi-Fi network** (note: ESP32 supports **2.4 GHz** Wi-Fi only, not 5 GHz).

---

### Step 3: Allow Port `8080` Through Your Firewall

Docker automatically opens port `1883` (Mosquitto), **but your host firewall may block port `8080` (Spring Boot)**. If blocked, your ESP32 will connect to MQTT fine, yet fail firmware downloads with `HTTP download failed with status -1`.

On Linux with `ufw`:

```bash
# Recommended: allow only from your local network (adjust subnet if needed)
sudo ufw allow from 192.168.1.0/24 to any port 8080 proto tcp

# Or allow on all interfaces (local dev only)
sudo ufw allow 8080/tcp
```

---

### Step 4: Start the Spring Boot Backend

Check which JDK is active, and pass `JAVA_HOME` pointing to **JDK 25** if your system defaults to a newer JDK (like JDK 27):

```bash
# Optional: advertise your LAN IP so pairing responses hand it straight to the ESP32
export MQTT_ADVERTISED_HOST=192.168.1.9   # replace with your LAN IP

JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./OTA_Updates_Backend/mvnw -f OTA_Updates_Backend/pom.xml spring-boot:run
```

*(If JDK 25 is already your default `java -version`, you can omit `JAVA_HOME=...`.)*

Verify it's healthy:

```bash
curl http://localhost:8080/actuator/health
```

You should see `{"groups":["liveness","readiness"],"status":"UP"}`.

**Interactive API Docs (Swagger UI):** Open <http://localhost:8080/swagger-ui.html> in your browser to browse and try every backend endpoint.

---

### Step 5: Set Up the `ota` CLI Tool

In a **new terminal** (keep the backend running in the first one):

```bash
cd ota-cli
python3 -m venv .venv
.venv/bin/pip install -e ".[dev]"
```

Optional: activate the virtual environment so you can type `ota` instead of `.venv/bin/ota`:

```bash
source ota-cli/.venv/bin/activate
```

Point the CLI at your backend and log in (default seeded admin is `admin` / `admin123`):

```bash
ota config set-url http://localhost:8080
ota auth login
# Username: admin
# Password: ********  (hidden)

ota auth whoami
ota chip-types list
```

> **Where is my login stored?**  
> Your session cookie (`JSESSIONID`) and CSRF token (`XSRF-TOKEN`) are saved in `~/.config/ota-cli/session.json` with strict `0600` (owner-only) permissions. The CLI automatically attaches CSRF tokens to every mutating request.

---

## Part 2: Connect Your First ESP32 Board

You have **two ways** to connect an ESP32:
- **Option A — Automatic Pairing (Recommended):** Generate a short-lived 8-character code, flash it once, and the ESP32 automatically registers itself and saves its credentials in non-volatile memory (NVS).
- **Option B — Manual Registration:** Create the device with `ota devices create` and paste `DEVICE_ID` and `DEVICE_API_KEY` into `secrets.h`.

### Option A: Automatic Pairing (Recommended)

1. Generate a pairing code using the CLI (valid for 15 minutes):
   ```bash
   ota pairing initiate --name my-esp32 --chip-type NodeMCU-32S --ttl-minutes 15
   ```
   Copy the **Temp ID** it prints (8 uppercase letters/numbers, e.g., `AB12CD34`).

2. Copy the firmware secrets template:
   ```bash
   cd esp32-firmware
   cp include/secrets.h.example include/secrets.h
   ```

3. Edit `esp32-firmware/include/secrets.h` (`secrets.h` is gitignored so your Wi-Fi password won't be committed):
   ```cpp
   #pragma once

   // Your 2.4 GHz Wi-Fi credentials
   #define WIFI_SSID "YOUR_WIFI_NAME"
   #define WIFI_PASSWORD "YOUR_WIFI_PASSWORD"

   // Your computer's LAN IP (NOT localhost!)
   #define SERVER_BASE_URL "http://192.168.1.9:8080"
   #define MQTT_BROKER_HOST "192.168.1.9"
   #define MQTT_BROKER_PORT 1883

   // Mosquitto username/password you created in Step 1
   #define MQTT_USERNAME "ota_user"
   #define MQTT_PASSWORD "ota_password"

   // Leave these empty when pairing
   #define DEVICE_ID ""
   #define DEVICE_API_KEY ""

   // Paste the 8-character Temp ID from `ota pairing initiate`
   #define PAIRING_TEMP_ID "AB12CD34"
   ```

4. Build and flash the base firmware (`blink-2s` — full OTA client that blinks the built-in blue LED every 2 seconds):
   ```bash
   pio run -d esp32-firmware -e blink-2s --target upload
   ```
   *(If `upload` fails with `Failed to start stub flasher`, flash at `115200` baud instead — see [Troubleshooting](#troubleshooting).)*

5. Watch the Serial Monitor:
   ```bash
   pio device monitor -d esp32-firmware -b 115200
   ```
   You'll see the ESP32 connect to Wi-Fi → claim `AB12CD34` → save its `deviceId`, `apiKey`, and MQTT host into NVS → reboot automatically → connect to MQTT and send its first heartbeat!

6. Confirm it shows up in the CLI:
   ```bash
   ota devices list
   ```

> **Tip:** To wipe the saved NVS credentials and pair a board again, type `RESET_CREDS` and press Enter in the Serial Monitor.

### Option B: Manual Registration

1. Register the device using its MAC address (if unsure, check the Serial Monitor on boot or `esptool` output):
   ```bash
   ota devices create --name my-esp32 --mac AA:BB:CC:DD:EE:FF --chip-type NodeMCU-32S
   ```
   Note the printed **ID** (that's the **Device ID** — *not* the Chip Type ID!) and **API Key**.

2. Fill `DEVICE_ID` and `DEVICE_API_KEY` in `esp32-firmware/include/secrets.h`, leaving `PAIRING_TEMP_ID ""`.

3. Flash `blink-2s` and watch `ota devices list` — once connected, its status becomes `ACTIVE` and `currentFirmwareVersion` reads `1.0.0-blink2s`.

---

## Part 3: Push Your First Over-The-Air Update

This project ships with **4 built-in test firmware environments** in `esp32-firmware/platformio.ini` so you can literally watch the blue onboard LED change blink speed over Wi-Fi:

| PlatformIO Env | Firmware Version | Built-In LED (GPIO 2) |
|---|---|---|
| `blink-2s` | `1.0.0-blink2s` | Blinks every **2 seconds** |
| `blink-5s` | `1.1.0-blink5s` | Blinks every **5 seconds** |
| `blink-10s` | `1.2.0-blink10s` | Blinks every **10 seconds** |
| `blink-1s` | `1.3.0-blink1s` | Blinks every **1 second** |

All 4 environments include the **full OTA client** (Wi-Fi, MQTT, SHA-256 + signature checks, rollback confirmation), so you can update from one to another endlessly without plugging in USB again.

### 1. Build a New Version

```bash
pio run -d esp32-firmware -e blink-5s
```

The compiled binary is written to:
`.claude/build`

### 2. Upload the Firmware to the Backend

Every firmware upload **requires** a `.bin` file, a version, a matching chip type, and a `--signature` (currently checked for presence on the backend and matched on the device; full RSA/ECDSA verification is planned in Stage 32):

```bash
ota firmware upload esp32-firmware/.pio/build/blink-5s/firmware.bin \
  --version 1.1.0-blink5s \
  --chip-type NodeMCU-32S \
  --signature my-release-sig-1.1.0 \
  --description "Built-in LED blinks every 5 seconds"
```

Copy the returned **Firmware ID** (or find it anytime with `ota firmware list`).

### 3. Push the Update to Your Device

```bash
ota assignments create \
  --firmware-id <firmware-id> \
  --device-id <device-id>
```

### 4. Watch It Happen!

Within ~25–30 seconds, the ESP32 will:
1. Receive the MQTT notification (`ota/{device_id}/notify`)
2. Report `STARTED` → `DOWNLOADING`
3. Stream the `.bin` from `/api/nodes/firmware/{id}/download` into its inactive OTA partition while computing SHA-256
4. Verify checksum & signature match, then report `DOWNLOADED` → `APPLYING`
5. Reboot into `1.1.0-blink5s` and report `SUCCESS` (if the new firmware fails to confirm, the ESP32 rolls back and reports `ROLLED_BACK`)

Check the result with:

```bash
ota history outcome <assignment-id>
ota devices get <device-id>
```

Your ESP32's blue LED is now blinking every **5 seconds** — no USB cable needed!

---

## Part 4: Updating Groups of Devices

When you have multiple ESP32s, organize them into groups:

```bash
# Create a group
ota groups create --name lab-bench --description "Lab test boards"

# Add devices to the group
ota devices add-group <device-id-1> lab-bench
ota devices add-group <device-id-2> lab-bench

# Push firmware to the whole group
ota assignments create --firmware-id <firmware-id> --group lab-bench
```

### Understanding `409 Conflict` Reports

To prevent accidental rollouts, the backend returns **HTTP 409** with a detailed report if:
- **A device already has an active rollout (`OVERRIDE_BUSY`):**
  - If the old rollout is still `PENDING`, you can replace it by re-running with `--confirm-override`.
  - If it is already `IN_PROGRESS`, wait for it to finish.
- **Some group members have no firmware for their chip type (`UNCOVERED_BOARDS`):**
  - Re-run with `--confirm-uncovered-boards` to update compatible boards and skip the rest.

The CLI prints the exact tables and the flags to re-run automatically.

### Recovering From Failed or Partial Updates

If an update fails (e.g., Wi-Fi dropped) or a group rollout ends as `PARTIALLY_COMPLETED`:

```bash
# See which devices succeeded, failed, rolled back, or didn't report
ota history outcome <assignment-id>

# Retry only the devices that did not succeed
ota history retry <assignment-id>

# Or close out a partial rollout as-is
ota history settle <assignment-id> --action LEAVE_AS_IS
```

---

## Everyday CLI Cheat Sheet

| Goal | Command |
|---|---|
| Log in / check user / log out | `ota auth login` · `ota auth whoami` · `ota auth logout` |
| List boards / groups / devices | `ota chip-types list` · `ota groups list` · `ota devices list` |
| Reveal API keys in device list | `ota devices list --show-key` |
| Script-friendly JSON output | Add `--json` to any read/create/update/outcome command |
| Skip delete/cancel prompts | Add `--yes` (or `-y`) |
| Pair a new board | `ota pairing initiate --name <name> --chip-type NodeMCU-32S` |
| Upload firmware | `ota firmware upload <file.bin> -v <ver> --chip-type <board> -s <sig>` |
| Push update to device or group | `ota assignments create --firmware-id <id> --device-id <id>` (or `--group <name>`) |
| Check rollout progress / logs | `ota history outcome <assignment-id>` · `ota history list` |
| Override backend URL once | Add `--url http://192.168.1.9:8080` |

For every command, option, and example, see [CLI_COMMANDS.md](CLI_COMMANDS.md).

---

## Troubleshooting

| Problem | Cause | Fix |
|---|---|---|
| Maven compile fails with `EndPosTable` / Lombok error | System default Java is JDK 27 | Run Maven with `JAVA_HOME=/usr/lib/jvm/java-25-openjdk` |
| Mosquitto container can't read `/mosquitto/config/passwd` | Wrong file owner/permissions on host | `sudo chown 1883:1883 mosquitto/config/passwd && sudo chmod 0700 mosquitto/config/passwd && docker compose restart mosquitto` |
| `HTTP download failed with status -1` on ESP32 | Host firewall (`ufw`) is blocking port `8080`, or `SERVER_BASE_URL` uses `localhost` | Use your LAN IP in `secrets.h` and run `sudo ufw allow from 192.168.1.0/24 to any port 8080 proto tcp` |
| ESP32 connects to MQTT but backend ignores its messages | `DEVICE_ID` in `secrets.h` doesn't match the DB device (common mix-up: pasting `chipTypeId` instead of `id`) | Double-check `DEVICE_ID` via `ota devices list` and ensure `DEVICE_API_KEY` matches `ota devices get <id>` |
| `pio run --target upload` fails with `Failed to start stub flasher` | Default baud rate (`460800`) is too fast for your USB-serial adapter | Flash manually at `115200` baud with `esptool`: see command below |
| Firmware upload fails with `413 Content Too Large` | Binary exceeds `16MB` multipart limit | Check you selected the right `.bin` (and adjust `spring.servlet.multipart.max-file-size` in `application.yaml` if needed) |
| ESP32 won't connect to Wi-Fi | Wrong credentials or 5 GHz network | ESP32 only supports **2.4 GHz** Wi-Fi; check `WIFI_SSID` / `WIFI_PASSWORD` in `secrets.h` |
| Live backend logs `Lost connection` while running `mvnw test` | Integration tests briefly reuse the `ota-updates-backend-inbound` MQTT client ID | Avoid running `mvnw test` while a live backend is connected to the same broker (or restart the backend afterward) |
| Forgot which server/user the CLI uses | Multiple environments | Run `ota config show` (never prints raw cookie values) |

### Manual Flash Fallback (`115200` baud)

```bash
/home/$USER/.platformio/packages/tool-esptool/esptool \
  --chip esp32 --port /dev/ttyUSB0 --baud 115200 write-flash -z \
  0x1000 esp32-firmware/.pio/build/blink-2s/bootloader.bin \
  0x8000 esp32-firmware/.pio/build/blink-2s/partitions.bin \
  0xe000 /home/$USER/.platformio/packages/framework-arduinoespressif32/tools/partitions/boot_app0.bin \
  0x10000 esp32-firmware/.pio/build/blink-2s/firmware.bin
```

---

## Security Notes (Before Using Outside a Local Lab)

This setup is ready for local development and testing. Before exposing it to the internet or production fleets, plan to complete the hardening stages tracked in [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md):
- **ECDSA P-256 Signing (Stage 32):** Generate your keypair offline with `ota signing keygen --out-dir ./signing-keys`, copy `signing_public_key.h` to `esp32-firmware/include/`, set `OTA_SIGNING_PUBLIC_KEY_PATH` on the backend, and sign uploads with `--sign-key ./signing-keys/firmware_private.pem`.
- **Stage 33 — TLS / HTTPS & MQTTS:** Traffic is currently plain HTTP (`:8080`) and MQTT (`:1883`).
- **Stage 34 — Credentials Cleanup:** Override default admin (`admin`/`admin123`) via `ADMIN_USERNAME`/`ADMIN_PASSWORD` env vars and move local `app.mqtt.username`/`password` in `application.yaml` to environment variables.

---

## Further Reading

- [CLI_COMMANDS.md](CLI_COMMANDS.md) — Complete reference for every `ota` CLI command and flag
- [BACKEND_CODEBASE_EXPLAINER.md](BACKEND_CODEBASE_EXPLAINER.md) — Detailed guide to every Spring Boot class and package
- [esp32-firmware/README.md](esp32-firmware/README.md) — Firmware architecture and module layout
- [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) — Development history (Stages 1–31) and upcoming roadmap (Stages 32–39)
- [Swagger UI](http://localhost:8080/swagger-ui.html) — Live interactive REST API explorer (when backend is running)
