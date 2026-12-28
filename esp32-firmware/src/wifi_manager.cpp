#include "wifi_manager.h"

#include <WiFi.h>
#include "config.h"

WifiManager::WifiManager(const char* ssid, const char* password,
                         unsigned long connectTimeoutMs, unsigned long reconnectIntervalMs)
    : ssid_(ssid),
      password_(password),
      connectTimeoutMs_(connectTimeoutMs),
      reconnectIntervalMs_(reconnectIntervalMs) {}

bool WifiManager::connect() {
    WiFi.mode(WIFI_STA);
    WiFi.setAutoReconnect(true);

    Serial.printf("[WiFi] Connecting to '%s'", ssid_);
    WiFi.begin(ssid_, password_);

    unsigned long startMs = millis();
    while (WiFi.status() != WL_CONNECTED && (millis() - startMs) < connectTimeoutMs_) {
        delay(WIFI_RETRY_DELAY_MS);
        Serial.print(".");
    }
    Serial.println();

    if (isConnected()) {
        Serial.println("[WiFi] Connected!");
        printDiagnostics();
        return true;
    }

    Serial.printf("[WiFi] Connection timed out after %lu ms (status=%d)\n",
                  connectTimeoutMs_, static_cast<int>(WiFi.status()));
    lastReconnectAttemptMs_ = millis();
    return false;
}

void WifiManager::ensureConnected() {
    if (isConnected()) {
        return;
    }

    unsigned long now = millis();
    if (now - lastReconnectAttemptMs_ < reconnectIntervalMs_) {
        return;
    }

    lastReconnectAttemptMs_ = now;
    Serial.println("[WiFi] Connection lost; attempting reconnect...");
    WiFi.disconnect(false, false);
    WiFi.begin(ssid_, password_);
}

bool WifiManager::isConnected() const {
    return WiFi.status() == WL_CONNECTED;
}

String WifiManager::getMacAddress() const {
    return WiFi.macAddress();
}

String WifiManager::getIpAddress() const {
    return isConnected() ? WiFi.localIP().toString() : "0.0.0.0";
}

int32_t WifiManager::getRssi() const {
    return isConnected() ? WiFi.RSSI() : 0;
}

void WifiManager::printDiagnostics() const {
    Serial.println("----------------------------------------");
    Serial.printf("SSID:       %s\n", WiFi.SSID().c_str());
    Serial.printf("IP Address: %s\n", getIpAddress().c_str());
    Serial.printf("MAC Addr:   %s\n", getMacAddress().c_str());
    Serial.printf("RSSI:       %ld dBm\n", static_cast<long>(getRssi()));
    Serial.println("----------------------------------------");
}
