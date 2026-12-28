#pragma once

#include <Arduino.h>

class ServerClient {
public:
    ServerClient(const char* baseUrl, const char* apiKey, int timeoutMs);

    // Calls GET /actuator/health and returns true on HTTP 2xx.
    bool checkHealth();

    // Calls GET /api/nodes/check-for-update with X-Device-Api-Key.
    // Returns true on HTTP 200 (authenticated); skips cleanly if apiKey is empty.
    bool verifyDeviceAuth();

    bool hasApiKey() const;

private:
    String buildUrl(const char* path) const;

    String baseUrl_;
    String apiKey_;
    int timeoutMs_;
};
