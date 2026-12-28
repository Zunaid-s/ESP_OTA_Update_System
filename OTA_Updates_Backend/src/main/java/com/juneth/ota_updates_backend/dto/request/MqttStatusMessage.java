package com.juneth.ota_updates_backend.dto.request;

import com.juneth.ota_updates_backend.enums.DeviceStatus;
import lombok.Builder;

/**
 * Inbound JSON heartbeat/telemetry message published by a node to {@code ota/{device_id}/status}.
 *
 * <p>Carries {@code apiKey} for per-message device authentication alongside status telemetry.</p>
 */
@Builder
public record MqttStatusMessage(
        String apiKey,
        String macAddress,
        String currentFirmwareVersion,
        DeviceStatus status,
        Integer freeHeap,
        Integer rssi
) {}
