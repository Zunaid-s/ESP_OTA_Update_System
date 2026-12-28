package com.juneth.ota_updates_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.UUID;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LiveStatusEvent(
        EventType eventType,
        UUID deviceId,
        String deviceName,
        UUID assignmentId,
        String assignmentStatus,
        UUID firmwareImageId,
        String version,
        String previousVersion,
        String status,
        String errorMessage,
        Integer freeHeap,
        Integer rssi,
        String tempId,
        LocalDateTime timestamp
) {
    public enum EventType {
        UPDATE_PROGRESS,
        ASSIGNMENT_STATUS,
        DEVICE_STATUS,
        PAIRING_STATUS
    }
}
