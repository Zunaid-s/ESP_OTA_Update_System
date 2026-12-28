#include <Arduino.h>

#include "config.h"
#include "mqtt_client.h"
#include "ota_updater.h"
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

static OtaMqttClient mqttClient(
    MQTT_BROKER_HOST,
    MQTT_BROKER_PORT,
    MQTT_USERNAME,
    MQTT_PASSWORD,
    DEVICE_ID,
    DEVICE_API_KEY,
    MQTT_RECONNECT_INTERVAL_MS
);

static OtaUpdater otaUpdater(
    SERVER_BASE_URL,
    DEVICE_API_KEY,
    mqttClient
);

static unsigned long lastServerCheckMs = 0;
static unsigned long lastMqttStatusMs = 0;
static unsigned long lastBootCheckAttemptMs = 0;
static bool initialChecksDone = false;
static bool wasMqttConnected = false;
static bool bootUpdateCheckDone = false;

static bool hasPendingUpdateNotification = false;
static bool otaInProgress = false;
static UpdateNotification pendingNotification;

static void onUpdateNotification(const UpdateNotification& notification) {
    Serial.println("========================================");
    Serial.println("[OTA] Update notification received!");
    Serial.printf("  Assignment ID: %s\n", notification.assignmentId.c_str());
    Serial.printf("  Firmware ID:   %s\n", notification.firmwareImageId.c_str());
    Serial.printf("  Version:       %s\n", notification.version.c_str());
    Serial.printf("  Chip Type:     %s\n", notification.chipTypeName.c_str());
    Serial.printf("  File Size:     %llu bytes\n", static_cast<unsigned long long>(notification.fileSize));
    Serial.printf("  Checksum:      %s\n", notification.checksum.c_str());
    Serial.printf("  Signature:     %s\n", notification.signature.c_str());
    Serial.println("========================================");

    if (otaInProgress) {
        Serial.println("[OTA] Update already in progress; ignoring notification");
        return;
    }

    if (notification.chipTypeName != BOARD_NAME) {
        Serial.printf("[OTA] WARNING: Ignoring notification for board '%s' (this device is '%s')\n",
                      notification.chipTypeName.c_str(), BOARD_NAME);
        return;
    }

    // Defer execution to loop() so we don't run HTTP/Update inside the PubSubClient callback.
    pendingNotification = notification;
    hasPendingUpdateNotification = true;
}

void setup() {
    Serial.begin(SERIAL_BAUD_RATE);
    delay(500);

    Serial.println();
    Serial.println("========================================");
    Serial.println("ESP32 OTA Client - Stage 22");
    Serial.printf("Board:   %s\n", BOARD_NAME);
    Serial.printf("Version: %s\n", FIRMWARE_VERSION);
    Serial.printf("Server:  %s\n", SERVER_BASE_URL);
    Serial.printf("MQTT:    %s:%u\n", MQTT_BROKER_HOST, MQTT_BROKER_PORT);
    Serial.println("========================================");

    mqttClient.setUpdateCallback(onUpdateNotification);
    mqttClient.begin();

    if (wifiManager.connect()) {
        serverClient.checkHealth();
        initialChecksDone = true;
        lastServerCheckMs = millis();
    }
}

void loop() {
    wifiManager.ensureConnected();

    if (!wifiManager.isConnected()) {
        wasMqttConnected = false;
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
        serverClient.checkHealth();
        lastServerCheckMs = now;
    }

    mqttClient.loop();
    bool mqttNowConnected = mqttClient.isConnected();

    if (mqttNowConnected) {
        if (otaUpdater.hasPendingConfirmation()) {
            otaUpdater.confirmPendingUpdate();
        }

        if (!wasMqttConnected || (now - lastMqttStatusMs) >= MQTT_STATUS_INTERVAL_MS) {
            mqttClient.publishStatus(
                "ACTIVE",
                wifiManager.getMacAddress().c_str(),
                FIRMWARE_VERSION,
                wifiManager.getRssi()
            );
            lastMqttStatusMs = now;
        }

        // Run boot check-for-update once, only after any post-reboot confirmation clears NVS.
        if (!bootUpdateCheckDone
            && !otaInProgress
            && !otaUpdater.hasPendingConfirmation()
            && serverClient.hasApiKey()
            && (lastBootCheckAttemptMs == 0 || (now - lastBootCheckAttemptMs) >= CHECK_UPDATE_RETRY_INTERVAL_MS)) {
            lastBootCheckAttemptMs = now;
            UpdateNotification bootNotification;
            bool updateAvailable = false;
            if (serverClient.checkForUpdate(bootNotification, updateAvailable)) {
                bootUpdateCheckDone = true;
                if (updateAvailable) {
                    onUpdateNotification(bootNotification);
                }
            }
        }
    }
    wasMqttConnected = mqttNowConnected;

    if (hasPendingUpdateNotification && !otaInProgress && !otaUpdater.hasPendingConfirmation()) {
        hasPendingUpdateNotification = false;
        otaInProgress = true;
        otaUpdater.performUpdate(pendingNotification);
        otaInProgress = false;
    }

    delay(50);
}
