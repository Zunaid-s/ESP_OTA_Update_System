package com.juneth.ota_updates_backend.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.util.Set;
import java.util.UUID;

@Builder
public record InitiatePairingRequest(
        @NotBlank(message = "Device name is required")
        @Size(max = 255, message = "Device name must not exceed 255 characters")
        String name,

        @NotNull(message = "Chip type ID is required")
        UUID chipTypeId,

        Set<UUID> groupIds,

        @Min(value = 1, message = "TTL must be at least 1 minute")
        @Max(value = 60, message = "TTL must not exceed 60 minutes")
        Integer ttlMinutes
) {}
