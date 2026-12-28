#pragma once

// Firmware metadata
#define FIRMWARE_VERSION "0.1.0-stage19"
#define BOARD_NAME "NodeMCU-32S"

// Serial configuration
#define SERIAL_BAUD_RATE 115200

// WiFi timing (milliseconds)
#define WIFI_CONNECT_TIMEOUT_MS 15000
#define WIFI_RECONNECT_INTERVAL_MS 10000
#define WIFI_RETRY_DELAY_MS 500

// Backend HTTP timing (milliseconds)
#define HTTP_TIMEOUT_MS 5000
#define SERVER_HEALTH_CHECK_INTERVAL_MS 30000

// Backend API paths
#define SERVER_HEALTH_PATH "/actuator/health"
#define SERVER_CHECK_UPDATE_PATH "/api/nodes/check-for-update"
#define HEADER_DEVICE_API_KEY "X-Device-Api-Key"
