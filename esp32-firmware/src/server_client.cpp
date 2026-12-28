#include "server_client.h"

#include <ArduinoJson.h>
#include <HTTPClient.h>
#include <WiFi.h>
#include "config.h"

ServerClient::ServerClient(const char* baseUrl, const char* apiKey, int timeoutMs)
    : baseUrl_(baseUrl), apiKey_(apiKey), timeoutMs_(timeoutMs) {
    while (baseUrl_.endsWith("/")) {
        baseUrl_.remove(baseUrl_.length() - 1);
    }
}

bool ServerClient::hasApiKey() const {
    return apiKey_.length() > 0;
}

String ServerClient::buildUrl(const char* path) const {
    return baseUrl_ + path;
}

bool ServerClient::checkHealth() {
    if (WiFi.status() != WL_CONNECTED) {
        Serial.println("[Server] Skipping health check: WiFi not connected");
        return false;
    }

    String url = buildUrl(SERVER_HEALTH_PATH);
    HTTPClient http;
    http.setTimeout(timeoutMs_);
    http.begin(url);

    int statusCode = http.GET();
    if (statusCode > 0) {
        String body = http.getString();
        Serial.printf("[Server] GET %s -> HTTP %d: %s\n",
                      SERVER_HEALTH_PATH, statusCode, body.c_str());
        http.end();
        return statusCode >= 200 && statusCode < 300;
    }

    Serial.printf("[Server] GET %s failed: %s\n",
                  SERVER_HEALTH_PATH, http.errorToString(statusCode).c_str());
    http.end();
    return false;
}

bool ServerClient::checkForUpdate(UpdateNotification& outNotification, bool& outUpdateAvailable) {
    outUpdateAvailable = false;

    if (!hasApiKey()) {
        Serial.println("[Server] DEVICE_API_KEY not configured; skipping check-for-update");
        return false;
    }

    if (WiFi.status() != WL_CONNECTED) {
        Serial.println("[Server] Skipping check-for-update: WiFi not connected");
        return false;
    }

    String url = buildUrl(SERVER_CHECK_UPDATE_PATH);
    HTTPClient http;
    http.setTimeout(timeoutMs_);
    http.begin(url);
    http.addHeader(HEADER_DEVICE_API_KEY, apiKey_);

    int statusCode = http.GET();
    if (statusCode <= 0) {
        Serial.printf("[Server] GET %s failed: %s\n",
                      SERVER_CHECK_UPDATE_PATH, http.errorToString(statusCode).c_str());
        http.end();
        return false;
    }

    String body = http.getString();
    http.end();
    Serial.printf("[Server] GET %s -> HTTP %d: %s\n",
                  SERVER_CHECK_UPDATE_PATH, statusCode, body.c_str());

    if (statusCode == 401) {
        Serial.println("[Server] WARNING: Device API key was rejected (401 Unauthorized)");
        return false;
    }

    if (statusCode != HTTP_CODE_OK) {
        return false;
    }

    JsonDocument doc;
    DeserializationError err = deserializeJson(doc, body);
    if (err) {
        Serial.printf("[Server] Failed to parse check-for-update JSON: %s\n", err.c_str());
        return false;
    }

    bool available = doc["updateAvailable"] | false;
    if (!available) {
        Serial.println("[Server] No pending firmware update on boot check");
        outUpdateAvailable = false;
        return true;
    }

    outNotification.assignmentId = doc["assignmentId"] | "";
    outNotification.firmwareImageId = doc["firmwareImageId"] | "";
    outNotification.version = doc["version"] | "";
    outNotification.chipTypeName = doc["chipTypeName"] | "";
    outNotification.fileSize = doc["fileSize"] | 0ULL;
    outNotification.checksum = doc["checksum"] | "";
    outNotification.signature = doc["signature"] | "";

    if (outNotification.assignmentId.isEmpty() || outNotification.firmwareImageId.isEmpty()) {
        Serial.println("[Server] WARNING: check-for-update payload missing assignmentId or firmwareImageId");
        return false;
    }

    outUpdateAvailable = true;
    return true;
}
