#include "credential_store.h"

#include <Preferences.h>
#include "config.h"

namespace {
constexpr const char* KEY_DEVICE_ID = "dev_id";
constexpr const char* KEY_API_KEY = "api_key";
constexpr const char* KEY_MQTT_HOST = "mqtt_host";
constexpr const char* KEY_MQTT_PORT = "mqtt_port";
}  // namespace

bool CredentialStore::hasCredentials() const {
    DeviceCredentials creds;
    return load(creds);
}

bool CredentialStore::load(DeviceCredentials& outCreds) const {
    Preferences prefs;
    if (!prefs.begin(CREDS_NVS_NAMESPACE, true)) {
        return false;
    }

    outCreds.deviceId = prefs.getString(KEY_DEVICE_ID, "");
    outCreds.apiKey = prefs.getString(KEY_API_KEY, "");
    outCreds.mqttBrokerHost = prefs.getString(KEY_MQTT_HOST, "");
    outCreds.mqttBrokerPort = prefs.getUShort(KEY_MQTT_PORT, 1883);
    prefs.end();

    return outCreds.isComplete();
}

bool CredentialStore::save(const DeviceCredentials& creds) const {
    if (!creds.isComplete()) {
        Serial.println("[Creds] Refusing to save incomplete credentials to NVS");
        return false;
    }

    Preferences prefs;
    if (!prefs.begin(CREDS_NVS_NAMESPACE, false)) {
        Serial.println("[Creds] ERROR: Failed to open NVS namespace for writing");
        return false;
    }

    prefs.putString(KEY_DEVICE_ID, creds.deviceId);
    prefs.putString(KEY_API_KEY, creds.apiKey);
    prefs.putString(KEY_MQTT_HOST, creds.mqttBrokerHost);
    prefs.putUShort(KEY_MQTT_PORT, creds.mqttBrokerPort);
    prefs.end();

    Serial.printf("[Creds] Saved device credentials to NVS (deviceId=%s, mqtt=%s:%u)\n",
                  creds.deviceId.c_str(), creds.mqttBrokerHost.c_str(), creds.mqttBrokerPort);
    return true;
}

void CredentialStore::clear() const {
    Preferences prefs;
    if (!prefs.begin(CREDS_NVS_NAMESPACE, false)) {
        Serial.println("[Creds] ERROR: Failed to open NVS namespace to clear credentials");
        return;
    }
    prefs.clear();
    prefs.end();
    Serial.println("[Creds] Cleared stored device credentials from NVS");
}
