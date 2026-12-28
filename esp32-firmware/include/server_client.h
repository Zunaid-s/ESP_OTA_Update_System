#pragma once

#include <Arduino.h>
#include "credential_store.h"
#include "mqtt_client.h"

class ServerClient {
public:
    ServerClient(const char* baseUrl, const char* apiKey, int timeoutMs);

    void setApiKey(const String& apiKey);

    // Calls GET /actuator/health and returns true on HTTP 2xx.
    bool checkHealth();

    // Calls GET /api/nodes/check-for-update with X-Device-Api-Key.
    // Returns true on HTTP 200 (sets outUpdateAvailable and, when true, populates outNotification).
    // Returns false when skipped (missing apiKey/WiFi), unauthorized (401), or on transport/parse error.
    bool checkForUpdate(UpdateNotification& outNotification, bool& outUpdateAvailable);

    // Calls POST /api/pairing/claim with tempId, macAddress, and running firmware version.
    // On HTTP 200, populates outCreds and returns true.
    // On permanent rejection (400/404/409), sets outPermanentError=true and returns false.
    bool claimPairing(const char* tempId,
                      const char* macAddress,
                      const char* firmwareVersion,
                      DeviceCredentials& outCreds,
                      bool& outPermanentError);

    bool hasApiKey() const;

private:
    String buildUrl(const char* path) const;

    String baseUrl_;
    String apiKey_;
    int timeoutMs_;
};
