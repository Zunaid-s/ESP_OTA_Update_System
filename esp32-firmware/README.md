# ESP32 OTA Update Firmware (`esp32-firmware`)

PlatformIO firmware project for the `NodeMCU-32S` board.

## Stage 19 Scope
- Non-blocking WiFi connection manager with auto-reconnect and serial diagnostics (`WifiManager`)
- Backend HTTP connectivity check (`GET /actuator/health`) and optional device API key verification (`GET /api/nodes/check-for-update`) via `ServerClient`
- Dual OTA partition layout (`min_spiffs.csv`) prepared for Stage 21
- Secrets isolated in gitignored `include/secrets.h`

## Setup
1. Copy the template config:
   ```bash
   cp include/secrets.h.example include/secrets.h
   ```
2. Fill in `WIFI_SSID`, `WIFI_PASSWORD`, `SERVER_BASE_URL` (your host LAN IP, not `localhost`), and optionally `DEVICE_ID` / `DEVICE_API_KEY`.
3. Build, upload, and monitor using PlatformIO:
   ```bash
   pio run
   pio run --target upload
   pio device monitor -b 115200
   ```

## Layout
- `include/config.h` — non-secret timing constants, API paths, and firmware metadata
- `include/secrets.h.example` — template for local credentials (`include/secrets.h` is gitignored)
- `include/wifi_manager.h` / `src/wifi_manager.cpp` — WiFi connect & non-blocking reconnect logic
- `include/server_client.h` / `src/server_client.cpp` — backend HTTP health & auth verification
- `src/main.cpp` — startup sequence and non-blocking main loop
