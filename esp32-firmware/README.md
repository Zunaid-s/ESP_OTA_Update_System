# ESP32 OTA Update Firmware (`esp32-firmware`)

PlatformIO firmware project for the `NodeMCU-32S` board.

## Current Scope (Stages 19–20)
- Non-blocking WiFi connection manager with auto-reconnect and serial diagnostics (`WifiManager`)
- Backend HTTP connectivity check (`GET /actuator/health`) and optional device API key verification (`GET /api/nodes/check-for-update`) via `ServerClient`
- MQTT client (`PubSubClient` + `ArduinoJson` v7, 1024-byte buffer) subscribing to `ota/{device_id}/notify` (QoS 1), publishing heartbeats to `ota/{device_id}/status` every 60s (and immediately on connect), and providing `publishProgress(...)` for Stage 21
- Dual OTA partition layout (`min_spiffs.csv`) prepared for Stage 21
- Secrets isolated in gitignored `include/secrets.h`

*(Note: `PubSubClient` subscribes at QoS 1, while `publish()` uses QoS 0.)*

## Setup
1. Copy the template config:
   ```bash
   cp include/secrets.h.example include/secrets.h
   ```
2. Fill in `WIFI_SSID`, `WIFI_PASSWORD`, `SERVER_BASE_URL` (your host LAN IP, not `localhost`), `MQTT_BROKER_HOST`, `MQTT_BROKER_PORT`, `MQTT_USERNAME`, `MQTT_PASSWORD`, and `DEVICE_ID` / `DEVICE_API_KEY`.
3. Build, upload, and monitor using PlatformIO:
   ```bash
   pio run
   pio run --target upload
   pio device monitor -b 115200
   ```

## Layout
- `include/config.h` — non-secret timing constants, MQTT limits, API paths, and firmware metadata
- `include/secrets.h.example` — template for local credentials (`include/secrets.h` is gitignored)
- `include/wifi_manager.h` / `src/wifi_manager.cpp` — WiFi connect & non-blocking reconnect logic
- `include/server_client.h` / `src/server_client.cpp` — backend HTTP health & auth verification
- `include/mqtt_client.h` / `src/mqtt_client.cpp` — MQTT subscribe (`notify`) & publish (`status`, `progress`)
- `src/main.cpp` — startup sequence and non-blocking main loop
