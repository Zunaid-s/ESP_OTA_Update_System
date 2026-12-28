package com.juneth.ota_updates_backend.dto.response;

import lombok.Builder;

import java.util.UUID;

/**
 * JSON payload published to {@code ota/{device_id}/notify} when an update is assigned to a node.
 */
@Builder
public record UpdateNotificationPayload(
        UUID assignmentId,
        UUID firmwareImageId,
        String version,
        String chipTypeName,
        Long fileSize,
        String checksum,
        String signature
) {}
