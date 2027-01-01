#include "ota_updater.h"

#include <HTTPClient.h>
#include <Preferences.h>
#include <SHA2Builder.h>
#include <Update.h>
#include <WiFi.h>
#include <esp_ota_ops.h>
#include "config.h"
#include "signature_verifier.h"

namespace {
constexpr const char* NVS_KEY_PENDING = "pending";
constexpr const char* NVS_KEY_ASSIGNMENT = "assign_id";
constexpr const char* NVS_KEY_FIRMWARE = "fw_id";
constexpr const char* NVS_KEY_PREV_VER = "prev_ver";
constexpr const char* NVS_KEY_NEW_VER = "new_ver";
}  // namespace

OtaUpdater::OtaUpdater(const char* serverBaseUrl,
                       const char* apiKey,
                       OtaMqttClient& mqttClient)
    : baseUrl_(serverBaseUrl), apiKey_(apiKey), mqttClient_(mqttClient) {
    while (baseUrl_.endsWith("/")) {
        baseUrl_.remove(baseUrl_.length() - 1);
    }
}

void OtaUpdater::setApiKey(const String& apiKey) {
    apiKey_ = apiKey;
}

bool OtaUpdater::hasPendingConfirmation() const {
    Preferences prefs;
    if (!prefs.begin(OTA_NVS_NAMESPACE, true)) {
        return false;
    }
    bool pending = prefs.getBool(NVS_KEY_PENDING, false);
    prefs.end();
    return pending;
}

void OtaUpdater::savePendingConfirmation(const UpdateNotification& notification,
                                         const char* previousVersion) {
    Preferences prefs;
    if (!prefs.begin(OTA_NVS_NAMESPACE, false)) {
        Serial.println("[OTA] WARNING: Failed to open NVS to store pending confirmation");
        return;
    }
    prefs.putBool(NVS_KEY_PENDING, true);
    prefs.putString(NVS_KEY_ASSIGNMENT, notification.assignmentId);
    prefs.putString(NVS_KEY_FIRMWARE, notification.firmwareImageId);
    prefs.putString(NVS_KEY_PREV_VER, previousVersion);
    prefs.putString(NVS_KEY_NEW_VER, notification.version);
    prefs.end();
}

void OtaUpdater::clearPendingConfirmation() {
    Preferences prefs;
    if (!prefs.begin(OTA_NVS_NAMESPACE, false)) {
        return;
    }
    prefs.clear();
    prefs.end();
}

void OtaUpdater::confirmPendingUpdate() {
    Preferences prefs;
    if (!prefs.begin(OTA_NVS_NAMESPACE, true)) {
        return;
    }
    bool pending = prefs.getBool(NVS_KEY_PENDING, false);
    if (!pending) {
        prefs.end();
        return;
    }

    String assignmentId = prefs.getString(NVS_KEY_ASSIGNMENT, "");
    String firmwareId = prefs.getString(NVS_KEY_FIRMWARE, "");
    String prevVersion = prefs.getString(NVS_KEY_PREV_VER, "");
    String newVersion = prefs.getString(NVS_KEY_NEW_VER, "");
    prefs.end();

    if (!mqttClient_.isConnected()) {
        return;
    }

    // Mark running OTA partition valid if ESP-IDF rollback verification is active.
    const esp_partition_t* running = esp_ota_get_running_partition();
    esp_ota_img_states_t otaState;
    if (running != nullptr && esp_ota_get_state_partition(running, &otaState) == ESP_OK) {
        if (otaState == ESP_OTA_IMG_PENDING_VERIFY) {
            if (esp_ota_mark_app_valid_cancel_rollback() == ESP_OK) {
                Serial.println("[OTA] Marked running OTA image as valid (rollback cancelled)");
            } else {
                Serial.println("[OTA] WARNING: Failed to mark running OTA image valid");
            }
        }
    }

    bool versionMatches = newVersion == FIRMWARE_VERSION;
    const char* terminalStatus = versionMatches ? "SUCCESS" : "ROLLED_BACK";
    const char* errorMsg = versionMatches
        ? nullptr
        : "Booted firmware version does not match target version after reboot";

    Serial.printf("[OTA] Confirming pending update (assignment=%s, running=%s, target=%s) -> %s\n",
                  assignmentId.c_str(), FIRMWARE_VERSION, newVersion.c_str(), terminalStatus);

    bool sent = mqttClient_.publishProgress(
        assignmentId.c_str(),
        firmwareId.c_str(),
        terminalStatus,
        prevVersion.c_str(),
        newVersion.c_str(),
        errorMsg,
        false
    );

    if (sent) {
        mqttClient_.loop();
        clearPendingConfirmation();
        Serial.println("[OTA] Post-reboot confirmation sent and NVS cleared");
    } else {
        Serial.println("[OTA] WARNING: Failed to publish post-reboot confirmation; will retry");
    }
}

bool OtaUpdater::publishStep(const UpdateNotification& notification,
                             const char* status,
                             const char* errorMessage,
                             bool abandonPrevious) {
    bool ok = mqttClient_.publishProgress(
        notification.assignmentId.c_str(),
        notification.firmwareImageId.c_str(),
        status,
        FIRMWARE_VERSION,
        notification.version.c_str(),
        errorMessage,
        abandonPrevious
    );
    mqttClient_.loop();
    return ok;
}

bool OtaUpdater::equalsIgnoreCase(const String& a, const String& b) {
    if (a.length() != b.length()) {
        return false;
    }
    String la = a;
    String lb = b;
    la.toLowerCase();
    lb.toLowerCase();
    return la == lb;
}

bool OtaUpdater::performUpdate(const UpdateNotification& notification, bool abandonPrevious) {
    Serial.println("========================================");
    Serial.printf("[OTA] Starting update to version '%s'\n", notification.version.c_str());

    if (WiFi.status() != WL_CONNECTED) {
        Serial.println("[OTA] Aborted: WiFi not connected");
        return false;
    }

    if (notification.chipTypeName != BOARD_NAME) {
        Serial.printf("[OTA] Rejected: board mismatch (expected '%s', got '%s')\n",
                      BOARD_NAME, notification.chipTypeName.c_str());
        return false;
    }

    if (notification.checksum.isEmpty()) {
        Serial.println("[OTA] Rejected: missing SHA-256 checksum in notification");
        return false;
    }

    if (notification.signature.isEmpty()) {
        Serial.println("[OTA] Rejected: unsigned firmware (empty signature)");
        return false;
    }

    if (notification.version == FIRMWARE_VERSION) {
        Serial.printf("[OTA] WARNING: Target version '%s' matches running version (allowed in dev)\n",
                      FIRMWARE_VERSION);
    }

    // 1. Report STARTED
    publishStep(notification, "STARTED", nullptr, abandonPrevious);

    // 2. Open streaming HTTP download
    char pathBuf[128];
    snprintf(pathBuf, sizeof(pathBuf), SERVER_DOWNLOAD_PATH_FMT, notification.firmwareImageId.c_str());
    String url = baseUrl_ + pathBuf;

    HTTPClient http;
    http.setTimeout(OTA_DOWNLOAD_TIMEOUT_MS);
    const char* collectKeys[] = {HEADER_FW_VERSION, HEADER_FW_CHECKSUM, HEADER_FW_SIGNATURE};
    http.collectHeaders(collectKeys, 3);

    Serial.printf("[OTA] Downloading from %s\n", url.c_str());
    http.begin(url);
    http.addHeader(HEADER_DEVICE_API_KEY, apiKey_);

    int httpCode = http.GET();
    if (httpCode != HTTP_CODE_OK) {
        String err = "HTTP download failed with status " + String(httpCode);
        Serial.printf("[OTA] %s\n", err.c_str());
        http.end();
        publishStep(notification, "FAILED", err.c_str());
        return false;
    }

    int contentLength = http.getSize();
    if (contentLength <= 0) {
        const char* err = "Invalid or missing Content-Length header";
        Serial.printf("[OTA] %s\n", err);
        http.end();
        publishStep(notification, "FAILED", err);
        return false;
    }

    String headerChecksum = http.header(HEADER_FW_CHECKSUM);
    String headerSignature = http.header(HEADER_FW_SIGNATURE);

    if (headerSignature.isEmpty() || headerSignature != notification.signature) {
        const char* err = "Signature header missing or does not match notification";
        Serial.printf("[OTA] %s\n", err);
        http.end();
        publishStep(notification, "FAILED", err);
        return false;
    }

    String expectedChecksum = headerChecksum.isEmpty() ? notification.checksum : headerChecksum;
    if (!equalsIgnoreCase(expectedChecksum, notification.checksum)) {
        const char* err = "Checksum header does not match notification";
        Serial.printf("[OTA] %s\n", err);
        http.end();
        publishStep(notification, "FAILED", err);
        return false;
    }

    if (!Update.begin(static_cast<size_t>(contentLength), U_FLASH)) {
        String err = String("Update.begin failed: ") + Update.errorString();
        Serial.printf("[OTA] %s\n", err.c_str());
        http.end();
        publishStep(notification, "FAILED", err.c_str());
        return false;
    }

    // 3. Report DOWNLOADING
    publishStep(notification, "DOWNLOADING");

    // 4. Stream binary into inactive OTA partition while hashing SHA-256
    WiFiClient* stream = http.getStreamPtr();
    uint8_t buffer[OTA_BUFFER_SIZE];
    size_t totalWritten = 0;

    SHA256Builder sha256;
    sha256.begin();

    unsigned long lastDataMs = millis();
    while (http.connected() && totalWritten < static_cast<size_t>(contentLength)) {
        size_t available = stream->available();
        if (available > 0) {
            size_t toRead = min(available, sizeof(buffer));
            int readBytes = stream->readBytes(buffer, toRead);
            if (readBytes > 0) {
                sha256.add(buffer, static_cast<size_t>(readBytes));
                size_t written = Update.write(buffer, static_cast<size_t>(readBytes));
                if (written != static_cast<size_t>(readBytes)) {
                    Update.abort();
                    http.end();
                    String err = String("Flash write failed: ") + Update.errorString();
                    Serial.printf("[OTA] %s\n", err.c_str());
                    publishStep(notification, "FAILED", err.c_str());
                    return false;
                }
                totalWritten += written;
                lastDataMs = millis();
            }
        } else {
            if ((millis() - lastDataMs) >= OTA_DOWNLOAD_TIMEOUT_MS) {
                Update.abort();
                http.end();
                const char* err = "Download stream timed out";
                Serial.printf("[OTA] %s\n", err);
                publishStep(notification, "FAILED", err);
                return false;
            }
            delay(2);
        }
        mqttClient_.loop();
    }

    sha256.calculate();
    http.end();

    if (totalWritten != static_cast<size_t>(contentLength)) {
        Update.abort();
        String err = "Incomplete download: wrote " + String(totalWritten)
                     + " of " + String(contentLength) + " bytes";
        Serial.printf("[OTA] %s\n", err.c_str());
        publishStep(notification, "FAILED", err.c_str());
        return false;
    }

    // 5. Verify computed SHA-256 against expected checksum
    String computedChecksum = sha256.toString();
    if (!equalsIgnoreCase(computedChecksum, expectedChecksum)) {
        Update.abort();
        String err = "SHA-256 mismatch (computed=" + computedChecksum
                     + ", expected=" + expectedChecksum + ")";
        Serial.printf("[OTA] %s\n", err.c_str());
        publishStep(notification, "FAILED", err.c_str());
        return false;
    }

    // 5b. Cryptographically verify ECDSA P-256 signature over the computed SHA-256 digest
    uint8_t digestBytes[32];
    sha256.getBytes(digestBytes);
    String sigError;
    if (!SignatureVerifier::verifySha256Base64(digestBytes, headerSignature, sigError)) {
        Update.abort();
        Serial.printf("[OTA] %s\n", sigError.c_str());
        publishStep(notification, "FAILED", sigError.c_str());
        return false;
    }

    Serial.printf("[OTA] Downloaded %u bytes; SHA-256 and ECDSA P-256 signature verified (%s)\n",
                  static_cast<unsigned int>(totalWritten), computedChecksum.c_str());

    // 6. Report DOWNLOADED
    publishStep(notification, "DOWNLOADED");

    // 7. Report APPLYING
    publishStep(notification, "APPLYING");

    // 8. Finalize OTA partition switch
    if (!Update.end(true)) {
        String err = String("Update.end failed: ") + Update.errorString();
        Serial.printf("[OTA] %s\n", err.c_str());
        publishStep(notification, "FAILED", err.c_str());
        return false;
    }

    // 9. Save pending confirmation in NVS so post-reboot boot reports SUCCESS / ROLLED_BACK
    savePendingConfirmation(notification, FIRMWARE_VERSION);

    Serial.println("[OTA] Firmware applied cleanly. Rebooting into new partition...");
    Serial.println("========================================");
    Serial.flush();
    delay(OTA_REBOOT_DELAY_MS);
    ESP.restart();
    return true;
}
