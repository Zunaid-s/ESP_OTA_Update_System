#include <Arduino.h>

#include "config.h"
#include "credential_store.h"
#include "mqtt_client.h"
#include "ota_updater.h"
#include "server_client.h"
#include "wifi_manager.h"

#if __has_include("secrets.h")
#include "secrets.h"
#else
#error "Missing include/secrets.h. Copy include/secrets.h.example to include/secrets.h and fill in your credentials."
#endif

#ifndef PAIRING_TEMP_ID
#define PAIRING_TEMP_ID ""
#endif

static CredentialStore credentialStore;
static DeviceCredentials activeCreds;

static WifiManager wifiManager(
    WIFI_SSID,
    WIFI_PASSWORD,
    WIFI_CONNECT_TIMEOUT_MS,
    WIFI_RECONNECT_INTERVAL_MS
);

static ServerClient serverClient(
    SERVER_BASE_URL,
    "",
    HTTP_TIMEOUT_MS
);

static OtaMqttClient mqttClient(
    MQTT_BROKER_HOST,
    MQTT_BROKER_PORT,
    MQTT_USERNAME,
    MQTT_PASSWORD,
    "",
    "",
    MQTT_RECONNECT_INTERVAL_MS
);

static OtaUpdater otaUpdater(
    SERVER_BASE_URL,
    "",
    mqttClient
);

static unsigned long lastServerCheckMs = 0;
static unsigned long lastMqttStatusMs = 0;
static unsigned long lastBootCheckAttemptMs = 0;
static unsigned long lastPairingAttemptMs = 0;
static unsigned long lastLedToggleMs = 0;
static bool ledState = false;
static bool initialChecksDone = false;
static bool wasMqttConnected = false;
static bool bootUpdateCheckDone = false;
static bool pairingMode = false;
static bool pairingStopped = false;

static void updateStatusLed() {
#if LED_BLINK_INTERVAL_MS > 0
    unsigned long now = millis();
    if ((now - lastLedToggleMs) >= LED_BLINK_INTERVAL_MS) {
        lastLedToggleMs = now;
        ledState = !ledState;
        digitalWrite(LED_BUILTIN_PIN, ledState ? HIGH : LOW);
    }
#endif
}

static bool hasPendingUpdateNotification = false;
static bool otaInProgress = false;
static UpdateNotification pendingNotification;

static void handleSerialCommands() {
    if (!Serial.available()) {
        return;
    }
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    if (cmd == SERIAL_CMD_RESET_CREDS) {
        Serial.println("[System] RESET_CREDS received — clearing NVS credentials and rebooting...");
        credentialStore.clear();
        Serial.flush();
        delay(300);
        ESP.restart();
    }
}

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

static void loadActiveCredentials() {
    if (credentialStore.load(activeCreds)) {
        Serial.printf("[Creds] Loaded credentials from NVS (deviceId=%s)\n",
                      activeCreds.deviceId.c_str());
    } else if (strlen(DEVICE_ID) > 0 && strlen(DEVICE_API_KEY) > 0) {
        activeCreds.deviceId = DEVICE_ID;
        activeCreds.apiKey = DEVICE_API_KEY;
        activeCreds.mqttBrokerHost = MQTT_BROKER_HOST;
        activeCreds.mqttBrokerPort = MQTT_BROKER_PORT;
        Serial.printf("[Creds] NVS empty; using fallback credentials from secrets.h (deviceId=%s)\n",
                      activeCreds.deviceId.c_str());
    }

    if (activeCreds.isComplete()) {
        if (activeCreds.mqttBrokerHost.isEmpty()) {
            activeCreds.mqttBrokerHost = MQTT_BROKER_HOST;
            activeCreds.mqttBrokerPort = MQTT_BROKER_PORT;
        }
        serverClient.setApiKey(activeCreds.apiKey);
        otaUpdater.setApiKey(activeCreds.apiKey);
        mqttClient.configure(
            activeCreds.mqttBrokerHost.c_str(),
            activeCreds.mqttBrokerPort,
            activeCreds.deviceId.c_str(),
            activeCreds.apiKey.c_str()
        );
        mqttClient.setUpdateCallback(onUpdateNotification);
        mqttClient.begin();
    } else {
        pairingMode = true;
        if (strlen(PAIRING_TEMP_ID) > 0) {
            Serial.printf("[Pairing] No credentials found; entering pairing mode with tempId='%s'\n",
                          PAIRING_TEMP_ID);
        } else {
            pairingStopped = true;
            Serial.println("[Pairing] No credentials in NVS/secrets.h and PAIRING_TEMP_ID is empty.");
            Serial.println("[Pairing] Set PAIRING_TEMP_ID (or DEVICE_ID/DEVICE_API_KEY) in secrets.h.");
        }
    }
}

void setup() {
    Serial.begin(SERIAL_BAUD_RATE);
    delay(500);

    Serial.println();
    Serial.println("========================================");
    Serial.println("ESP32 OTA Client - Stage 31");
    Serial.printf("Board:     %s\n", BOARD_NAME);
    Serial.printf("Version:   %s\n", FIRMWARE_VERSION);
    Serial.printf("Server:    %s\n", SERVER_BASE_URL);
    Serial.printf("LED Blink: %lu ms (GPIO %d)\n",
                  static_cast<unsigned long>(LED_BLINK_INTERVAL_MS),
                  LED_BUILTIN_PIN);
    Serial.println("Type 'RESET_CREDS' over Serial to clear stored NVS credentials.");
    Serial.println("========================================");

#if LED_BLINK_INTERVAL_MS > 0
    pinMode(LED_BUILTIN_PIN, OUTPUT);
    digitalWrite(LED_BUILTIN_PIN, LOW);
#endif

    loadActiveCredentials();

    if (wifiManager.connect()) {
        serverClient.checkHealth();
        initialChecksDone = true;
        lastServerCheckMs = millis();
    }
}

void loop() {
    updateStatusLed();
    handleSerialCommands();
    wifiManager.ensureConnected();

    if (!wifiManager.isConnected()) {
        wasMqttConnected = false;
        delay(100);
        return;
    }

    unsigned long now = millis();
    if (!initialChecksDone) {
        Serial.println("[WiFi] Connected after initial retry!");
        wifiManager.printDiagnostics();
        serverClient.checkHealth();
        initialChecksDone = true;
        lastServerCheckMs = now;
    }

    // --- Pairing mode ---
    if (pairingMode) {
        if (!pairingStopped
            && (lastPairingAttemptMs == 0 || (now - lastPairingAttemptMs) >= PAIRING_RETRY_INTERVAL_MS)) {
            lastPairingAttemptMs = now;
            DeviceCredentials claimed;
            bool permanentError = false;
            if (serverClient.claimPairing(
                    PAIRING_TEMP_ID,
                    wifiManager.getMacAddress().c_str(),
                    FIRMWARE_VERSION,
                    claimed,
                    permanentError)) {
                if (claimed.mqttBrokerHost.isEmpty()) {
                    claimed.mqttBrokerHost = MQTT_BROKER_HOST;
                    claimed.mqttBrokerPort = MQTT_BROKER_PORT;
                }
                if (credentialStore.save(claimed)) {
                    Serial.println("[Pairing] Credentials persisted to NVS. Rebooting into normal mode...");
                    Serial.flush();
                    delay(OTA_REBOOT_DELAY_MS);
                    ESP.restart();
                } else {
                    pairingStopped = true;
                }
            } else if (permanentError) {
                pairingStopped = true;
            }
        }
        delay(100);
        return;
    }

    // --- Normal operation mode ---
    if ((now - lastServerCheckMs) >= SERVER_HEALTH_CHECK_INTERVAL_MS) {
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
