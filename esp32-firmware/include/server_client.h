#pragma once

#include <Arduino.h>
#include "mqtt_client.h"

class ServerClient {
public:
    ServerClient(const char* baseUrl, const char* apiKey, int timeoutMs);

    // Calls GET /actuator/health and returns true on HTTP 2xx.
    bool checkHealth();

    // Calls GET /api/nodes/check-for-update with X-Device-Api-Key.
    // Returns true on HTTP 200 (sets outUpdateAvailable and, when true, populates outNotification).
    // Returns false when skipped (missing apiKey/WiFi), unauthorized (401), or on transport/parse error.
    bool checkForUpdate(UpdateNotification& outNotification, bool& outUpdateAvailable);

    bool hasApiKey() const;

private:
    String buildUrl(const char* path) const;

    String baseUrl_;
    String apiKey_;
    int timeoutMs_;
};
