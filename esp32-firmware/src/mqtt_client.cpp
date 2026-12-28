#include "mqtt_client.h"

#include <ArduinoJson.h>
#include "config.h"

OtaMqttClient::OtaMqttClient(const char* brokerHost,
                             uint16_t brokerPort,
                             const char* username,
                             const char* password,
                             const char* deviceId,
                             const char* apiKey,
                             unsigned long reconnectIntervalMs)
    : brokerHost_(brokerHost),
      brokerPort_(brokerPort),
      username_(username),
      password_(password),
      deviceId_(deviceId),
      apiKey_(apiKey),
      reconnectIntervalMs_(reconnectIntervalMs),
      client_(wifiClient_) {
    clientId_ = "esp32-" + deviceId_;
    notifyTopic_ = "ota/" + deviceId_ + "/notify";
    statusTopic_ = "ota/" + deviceId_ + "/status";
    progressTopic_ = "ota/" + deviceId_ + "/progress";
}

void OtaMqttClient::configure(const char* brokerHost,
                              uint16_t brokerPort,
                              const char* deviceId,
                              const char* apiKey) {
    brokerHost_ = brokerHost;
    brokerPort_ = brokerPort;
    deviceId_ = deviceId;
    apiKey_ = apiKey;
    clientId_ = "esp32-" + deviceId_;
    notifyTopic_ = "ota/" + deviceId_ + "/notify";
    statusTopic_ = "ota/" + deviceId_ + "/status";
    progressTopic_ = "ota/" + deviceId_ + "/progress";
}

bool OtaMqttClient::isConfigured() const {
    return brokerHost_.length() > 0 && deviceId_.length() > 0 && apiKey_.length() > 0;
}

void OtaMqttClient::begin() {
    if (!isConfigured()) {
        Serial.println("[MQTT] Not configured (missing brokerHost, DEVICE_ID, or DEVICE_API_KEY); skipping");
        return;
    }

    client_.setServer(brokerHost_.c_str(), brokerPort_);
    client_.setBufferSize(MQTT_BUFFER_SIZE);
    client_.setKeepAlive(MQTT_KEEPALIVE_SEC);
    client_.setCallback([this](char* topic, uint8_t* payload, unsigned int length) {
        handleMessage(topic, payload, length);
    });
}

void OtaMqttClient::setUpdateCallback(UpdateNotificationCallback callback) {
    updateCallback_ = std::move(callback);
}

bool OtaMqttClient::isConnected() {
    return client_.connected();
}

void OtaMqttClient::loop() {
    if (!isConfigured()) {
        return;
    }

    if (!client_.connected()) {
        unsigned long now = millis();
        if (lastReconnectAttemptMs_ == 0 || (now - lastReconnectAttemptMs_) >= reconnectIntervalMs_) {
            lastReconnectAttemptMs_ = now;
            reconnect();
        }
        return;
    }

    client_.loop();
}

bool OtaMqttClient::reconnect() {
    Serial.printf("[MQTT] Connecting to %s:%u as '%s'...\n",
                  brokerHost_.c_str(), brokerPort_, clientId_.c_str());

    bool connected;
    if (username_.length() > 0) {
        connected = client_.connect(clientId_.c_str(), username_.c_str(), password_.c_str());
    } else {
        connected = client_.connect(clientId_.c_str());
    }

    if (!connected) {
        Serial.printf("[MQTT] Connection failed (state=%d); retrying in %lu ms\n",
                      client_.state(), reconnectIntervalMs_);
        return false;
    }

    Serial.println("[MQTT] Connected!");
    bool subscribed = client_.subscribe(notifyTopic_.c_str(), MQTT_NOTIFY_QOS);
    if (subscribed) {
        Serial.printf("[MQTT] Subscribed to '%s' (QoS %d)\n", notifyTopic_.c_str(), MQTT_NOTIFY_QOS);
    } else {
        Serial.printf("[MQTT] WARNING: Failed to subscribe to '%s'\n", notifyTopic_.c_str());
    }
    return true;
}

void OtaMqttClient::handleMessage(char* topic, uint8_t* payload, unsigned int length) {
    Serial.printf("[MQTT] Message arrived on '%s' (%u bytes)\n", topic, length);

    if (notifyTopic_ != topic) {
        Serial.printf("[MQTT] Ignoring unexpected topic '%s'\n", topic);
        return;
    }

    JsonDocument doc;
    DeserializationError err = deserializeJson(doc, payload, length);
    if (err) {
        Serial.printf("[MQTT] Failed to parse notification JSON: %s\n", err.c_str());
        return;
    }

    UpdateNotification notification;
    notification.assignmentId = doc["assignmentId"] | "";
    notification.firmwareImageId = doc["firmwareImageId"] | "";
    notification.version = doc["version"] | "";
    notification.chipTypeName = doc["chipTypeName"] | "";
    notification.fileSize = doc["fileSize"] | 0ULL;
    notification.checksum = doc["checksum"] | "";
    notification.signature = doc["signature"] | "";

    if (notification.assignmentId.isEmpty() || notification.firmwareImageId.isEmpty()) {
        Serial.println("[MQTT] Ignoring notification missing assignmentId or firmwareImageId");
        return;
    }

    if (updateCallback_) {
        updateCallback_(notification);
    }
}

bool OtaMqttClient::publishStatus(const char* deviceStatus, const char* macAddress,
                                  const char* currentVersion, int32_t rssi) {
    if (!client_.connected()) {
        return false;
    }

    JsonDocument doc;
    doc["apiKey"] = apiKey_;
    doc["macAddress"] = macAddress;
    doc["currentFirmwareVersion"] = currentVersion;
    doc["status"] = deviceStatus;
    doc["freeHeap"] = ESP.getFreeHeap();
    doc["rssi"] = rssi;

    String out;
    serializeJson(doc, out);

    // Note: PubSubClient::publish sends at QoS 0
    bool ok = client_.publish(statusTopic_.c_str(), out.c_str(), false);
    if (ok) {
        Serial.printf("[MQTT] Published status to '%s' (status=%s, freeHeap=%lu, rssi=%ld)\n",
                      statusTopic_.c_str(), deviceStatus,
                      static_cast<unsigned long>(ESP.getFreeHeap()),
                      static_cast<long>(rssi));
    } else {
        Serial.printf("[MQTT] Failed to publish status to '%s'\n", statusTopic_.c_str());
    }
    return ok;
}

bool OtaMqttClient::publishProgress(const char* assignmentId,
                                    const char* firmwareImageId,
                                    const char* status,
                                    const char* previousVersion,
                                    const char* newVersion,
                                    const char* errorMessage,
                                    bool abandonPrevious) {
    if (!client_.connected()) {
        return false;
    }

    JsonDocument doc;
    doc["apiKey"] = apiKey_;
    doc["assignmentId"] = assignmentId;
    doc["firmwareImageId"] = firmwareImageId;
    doc["status"] = status;
    if (previousVersion != nullptr) {
        doc["previousVersion"] = previousVersion;
    }
    if (newVersion != nullptr) {
        doc["newVersion"] = newVersion;
    }
    if (errorMessage != nullptr) {
        doc["errorMessage"] = errorMessage;
    }
    doc["abandonPrevious"] = abandonPrevious;

    String out;
    serializeJson(doc, out);

    // Note: PubSubClient::publish sends at QoS 0
    bool ok = client_.publish(progressTopic_.c_str(), out.c_str(), false);
    if (ok) {
        Serial.printf("[MQTT] Published progress '%s' to '%s'\n", status, progressTopic_.c_str());
    } else {
        Serial.printf("[MQTT] Failed to publish progress '%s' to '%s'\n", status, progressTopic_.c_str());
    }
    return ok;
}
