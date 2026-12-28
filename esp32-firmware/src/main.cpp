#include <Arduino.h>

#include "config.h"
#include "server_client.h"
#include "wifi_manager.h"

#if __has_include("secrets.h")
#include "secrets.h"
#else
#error "Missing include/secrets.h. Copy include/secrets.h.example to include/secrets.h and fill in your credentials."
#endif

static WifiManager wifiManager(
    WIFI_SSID,
    WIFI_PASSWORD,
    WIFI_CONNECT_TIMEOUT_MS,
    WIFI_RECONNECT_INTERVAL_MS
);

static ServerClient serverClient(
    SERVER_BASE_URL,
    DEVICE_API_KEY,
    HTTP_TIMEOUT_MS
);

static unsigned long lastServerCheckMs = 0;
static bool initialChecksDone = false;

static void runServerChecks() {
    bool healthy = serverClient.checkHealth();
    if (healthy && serverClient.hasApiKey()) {
        serverClient.verifyDeviceAuth();
    }
}

void setup() {
    Serial.begin(SERIAL_BAUD_RATE);
    delay(500);

    Serial.println();
    Serial.println("========================================");
    Serial.println("ESP32 OTA Client - Stage 19");
    Serial.printf("Board:   %s\n", BOARD_NAME);
    Serial.printf("Version: %s\n", FIRMWARE_VERSION);
    Serial.printf("Server:  %s\n", SERVER_BASE_URL);
    Serial.println("========================================");

    if (wifiManager.connect()) {
        runServerChecks();
        initialChecksDone = true;
        lastServerCheckMs = millis();
    }
}

void loop() {
    wifiManager.ensureConnected();

    if (!wifiManager.isConnected()) {
        delay(100);
        return;
    }

    unsigned long now = millis();
    if (!initialChecksDone || (now - lastServerCheckMs) >= SERVER_HEALTH_CHECK_INTERVAL_MS) {
        if (!initialChecksDone) {
            Serial.println("[WiFi] Connected after initial retry!");
            wifiManager.printDiagnostics();
            initialChecksDone = true;
        }
        runServerChecks();
        lastServerCheckMs = now;
    }

    delay(50);
}
