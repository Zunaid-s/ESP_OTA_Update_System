#pragma once

#include <Arduino.h>
#include "mqtt_client.h"

class OtaUpdater {
public:
    OtaUpdater(const char* serverBaseUrl,
               const char* apiKey,
               OtaMqttClient& mqttClient);

    void setApiKey(const String& apiKey);

    // Executes the full OTA sequence (STARTED -> DOWNLOADING -> DOWNLOADED -> APPLYING -> reboot).
    // Returns false if aborted/failed (already reported FAILED over MQTT when possible).
    bool performUpdate(const UpdateNotification& notification, bool abandonPrevious = false);

    // Checks NVS for a pending post-reboot OTA confirmation.
    // Must be called once MQTT is connected. Publishes SUCCESS or ROLLED_BACK and clears NVS.
    void confirmPendingUpdate();

    // Returns true if an OTA update is currently awaiting post-reboot confirmation.
    bool hasPendingConfirmation() const;

private:
    bool publishStep(const UpdateNotification& notification,
                     const char* status,
                     const char* errorMessage = nullptr,
                     bool abandonPrevious = false);
    void savePendingConfirmation(const UpdateNotification& notification,
                                 const char* previousVersion);
    void clearPendingConfirmation();
    static bool equalsIgnoreCase(const String& a, const String& b);

    String baseUrl_;
    String apiKey_;
    OtaMqttClient& mqttClient_;
};
