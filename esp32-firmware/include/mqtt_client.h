#pragma once

#include <Arduino.h>
#include <PubSubClient.h>
#include <WiFiClient.h>
#include <functional>

struct UpdateNotification {
    String assignmentId;
    String firmwareImageId;
    String version;
    String chipTypeName;
    uint64_t fileSize = 0;
    String checksum;
    String signature;
};

using UpdateNotificationCallback = std::function<void(const UpdateNotification&)>;

class OtaMqttClient {
public:
    OtaMqttClient(const char* brokerHost,
                  uint16_t brokerPort,
                  const char* username,
                  const char* password,
                  const char* deviceId,
                  const char* apiKey,
                  unsigned long reconnectIntervalMs);

    void configure(const char* brokerHost,
                   uint16_t brokerPort,
                   const char* deviceId,
                   const char* apiKey);
    void begin();
    void loop();

    bool isConfigured() const;
    bool isConnected();
    void setUpdateCallback(UpdateNotificationCallback callback);

    // Publishes status heartbeat to ota/{device_id}/status (matches backend MqttStatusMessage)
    bool publishStatus(const char* deviceStatus, const char* macAddress,
                       const char* currentVersion, int32_t rssi);

    // Publishes OTA progress step to ota/{device_id}/progress (matches backend MqttProgressMessage)
    bool publishProgress(const char* assignmentId,
                         const char* firmwareImageId,
                         const char* status,
                         const char* previousVersion = nullptr,
                         const char* newVersion = nullptr,
                         const char* errorMessage = nullptr,
                         bool abandonPrevious = false);

private:
    bool reconnect();
    void handleMessage(char* topic, uint8_t* payload, unsigned int length);

    String brokerHost_;
    uint16_t brokerPort_;
    String username_;
    String password_;
    String deviceId_;
    String apiKey_;
    String clientId_;
    String notifyTopic_;
    String statusTopic_;
    String progressTopic_;
    unsigned long reconnectIntervalMs_;
    unsigned long lastReconnectAttemptMs_ = 0;

    WiFiClient wifiClient_;
    PubSubClient client_;
    UpdateNotificationCallback updateCallback_;
};
