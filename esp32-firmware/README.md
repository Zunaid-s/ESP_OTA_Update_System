# ESP32 OTA Update Firmware (`esp32-firmware`)

PlatformIO firmware project for the `NodeMCU-32S` board.

## Current Scope (Stages 19–24)
- Non-blocking WiFi connection manager with auto-reconnect and serial diagnostics (`WifiManager`)
- Automatic pairing flow (`CredentialStore` + `ServerClient::claimPairing(...)`):
  - Loads credentials (`deviceId`, `apiKey`, `mqttBrokerHost`, `mqttBrokerPort`) from NVS (`"creds"`), falling back to `DEVICE_ID` / `DEVICE_API_KEY` in `secrets.h` if NVS is empty.
  - If unconfigured and `PAIRING_TEMP_ID` is set, calls `POST /api/pairing/claim`, persists issued credentials to NVS, and reboots cleanly into normal mode.
  - Type `RESET_CREDS` in the Serial Monitor to clear NVS credentials and reboot for re-pairing.
- Backend HTTP health check (`GET /actuator/health`) and once-per-boot update check (`GET /api/nodes/check-for-update`) via `ServerClient`
- MQTT client (`PubSubClient` + `ArduinoJson` v7, 1024-byte buffer) subscribing to `ota/{device_id}/notify` (QoS 1), publishing heartbeats to `ota/{device_id}/status` every 60s (and immediately on connect), and publishing OTA progress steps to `ota/{device_id}/progress`
- OTA updater (`OtaUpdater`) streaming `.bin` files from `GET /api/nodes/firmware/{firmwareId}/download` directly into the inactive OTA partition (`min_spiffs.csv`), computing SHA-256 incrementally (`SHA256Builder`), verifying `X-Firmware-Signature` matches the notification, reporting `STARTED → DOWNLOADING → DOWNLOADED → APPLYING` over MQTT, persisting pending confirmation metadata in NVS (`"ota"`), rebooting, and reporting `SUCCESS` or `ROLLED_BACK` once back online
- Secrets isolated in gitignored `include/secrets.h`

*(Note: `PubSubClient` subscribes at QoS 1, while `publish()` uses QoS 0. Cryptographic RSA/ECDSA signature verification will follow once backend signing keys are implemented.)*

## Setup
1. Copy the template config:
   ```bash
   cp include/secrets.h.example include/secrets.h
   ```
2. Fill in `WIFI_SSID`, `WIFI_PASSWORD`, `SERVER_BASE_URL` (your host LAN IP, not `localhost`), `MQTT_USERNAME`, `MQTT_PASSWORD`, and either:
   - `PAIRING_TEMP_ID` (from `POST /api/pairing/initiate`) with `DEVICE_ID` / `DEVICE_API_KEY` left empty, **or**
   - manual fallback `DEVICE_ID` / `DEVICE_API_KEY` + `MQTT_BROKER_HOST` / `MQTT_BROKER_PORT`.
3. Build, upload, and monitor using PlatformIO:
   ```bash
   pio run
   pio run --target upload
   pio device monitor -b 115200
   ```

## Layout
- `include/config.h` — non-secret timing constants, MQTT/OTA/pairing limits, API paths, and firmware metadata
- `include/secrets.h.example` — template for local credentials (`include/secrets.h` is gitignored)
- `include/credential_store.h` / `src/credential_store.cpp` — NVS credential storage (`"creds"` namespace)
- `include/wifi_manager.h` / `src/wifi_manager.cpp` — WiFi connect & non-blocking reconnect logic
- `include/server_client.h` / `src/server_client.cpp` — backend HTTP health, boot `check-for-update`, and pairing claim client
- `include/mqtt_client.h` / `src/mqtt_client.cpp` — MQTT subscribe (`notify`) & publish (`status`, `progress`)
- `include/ota_updater.h` / `src/ota_updater.cpp` — streaming OTA download, SHA-256/signature checks, partition flash, and NVS post-reboot confirmation (`"ota"` namespace)
- `src/main.cpp` — startup sequence, pairing mode, `RESET_CREDS` serial command, boot update check, deferred OTA execution, and non-blocking main loop
