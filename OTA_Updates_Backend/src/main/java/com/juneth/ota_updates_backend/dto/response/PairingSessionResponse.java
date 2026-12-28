package com.juneth.ota_updates_backend.dto.response;

import com.juneth.ota_updates_backend.enums.PairingStatus;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

@Builder
public record PairingSessionResponse(
        UUID id,
        String tempId,
        String deviceName,
        UUID chipTypeId,
        String chipTypeName,
        Set<UUID> groupIds,
        PairingStatus status,
        UUID deviceId,
        String claimedMacAddress,
        LocalDateTime expiresAt,
        LocalDateTime claimedAt,
        LocalDateTime createdAt
) {}
