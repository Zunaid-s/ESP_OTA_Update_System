#pragma once

#include <Arduino.h>

struct DeviceCredentials {
    String deviceId;
    String apiKey;
    String mqttBrokerHost;
    uint16_t mqttBrokerPort = 1883;

    bool isComplete() const {
        return !deviceId.isEmpty() && !apiKey.isEmpty();
    }
};

class CredentialStore {
public:
    bool load(DeviceCredentials& outCreds) const;
    bool save(const DeviceCredentials& creds) const;
    void clear() const;
    bool hasCredentials() const;
};
