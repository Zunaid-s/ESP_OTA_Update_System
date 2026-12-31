#pragma once

// Firmware metadata (overridable via PlatformIO build_flags)
#ifndef FIRMWARE_VERSION
#define FIRMWARE_VERSION "0.5.0-stage24"
#endif
#define BOARD_NAME "NodeMCU-32S"

// Built-in LED blink configuration (0 disables blinking)
#ifndef LED_BUILTIN_PIN
#define LED_BUILTIN_PIN 2
#endif
#ifndef LED_BLINK_INTERVAL_MS
#define LED_BLINK_INTERVAL_MS 0
#endif

// Serial configuration
#define SERIAL_BAUD_RATE 115200

// WiFi timing (milliseconds)
#define WIFI_CONNECT_TIMEOUT_MS 15000
#define WIFI_RECONNECT_INTERVAL_MS 10000
#define WIFI_RETRY_DELAY_MS 500

// Backend HTTP timing (milliseconds)
#define HTTP_TIMEOUT_MS 5000
#define SERVER_HEALTH_CHECK_INTERVAL_MS 30000
#define CHECK_UPDATE_RETRY_INTERVAL_MS 15000

// Backend API paths
#define SERVER_HEALTH_PATH "/actuator/health"
#define SERVER_CHECK_UPDATE_PATH "/api/nodes/check-for-update"
#define SERVER_DOWNLOAD_PATH_FMT "/api/nodes/firmware/%s/download"
#define SERVER_PAIRING_CLAIM_PATH "/api/pairing/claim"
#define HEADER_DEVICE_API_KEY "X-Device-Api-Key"
#define HEADER_FW_VERSION "X-Firmware-Version"
#define HEADER_FW_CHECKSUM "X-Firmware-Checksum"
#define HEADER_FW_SIGNATURE "X-Firmware-Signature"

// MQTT configuration
#define MQTT_BUFFER_SIZE 1024
#define MQTT_KEEPALIVE_SEC 60
#define MQTT_RECONNECT_INTERVAL_MS 5000
#define MQTT_STATUS_INTERVAL_MS 60000
#define MQTT_NOTIFY_QOS 1

// OTA update configuration
#define OTA_BUFFER_SIZE 4096
#define OTA_DOWNLOAD_TIMEOUT_MS 60000
#define OTA_NVS_NAMESPACE "ota"
#define OTA_REBOOT_DELAY_MS 500

// Pairing & credential storage configuration
#define CREDS_NVS_NAMESPACE "creds"
#define PAIRING_RETRY_INTERVAL_MS 15000
#define SERIAL_CMD_RESET_CREDS "RESET_CREDS"
