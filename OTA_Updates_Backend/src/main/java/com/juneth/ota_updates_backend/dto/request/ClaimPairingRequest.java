package com.juneth.ota_updates_backend.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Builder;

@Builder
public record ClaimPairingRequest(
        @NotBlank(message = "Temporary pairing ID is required")
        @Pattern(regexp = "^[A-Za-z0-9]{8}$", message = "Temporary pairing ID must be 8 alphanumeric characters")
        String tempId,

        @NotBlank(message = "MAC address is required")
        @Pattern(
                regexp = "^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$",
                message = "MAC address must be in format XX:XX:XX:XX:XX:XX or XX-XX-XX-XX-XX-XX"
        )
        String macAddress,

        String currentFirmwareVersion
) {}
