#pragma once

#include <Arduino.h>

class WifiManager {
public:
    WifiManager(const char* ssid, const char* password,
                unsigned long connectTimeoutMs, unsigned long reconnectIntervalMs);

    // Attempts an initial blocking connection up to connectTimeoutMs.
    bool connect();

    // Non-blocking reconnect helper for loop().
    void ensureConnected();

    bool isConnected() const;
    String getMacAddress() const;
    String getIpAddress() const;
    int32_t getRssi() const;

    void printDiagnostics() const;

private:
    const char* ssid_;
    const char* password_;
    unsigned long connectTimeoutMs_;
    unsigned long reconnectIntervalMs_;
    unsigned long lastReconnectAttemptMs_ = 0;
};
