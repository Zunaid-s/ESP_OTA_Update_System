package com.juneth.ota_updates_backend.dto.request;

import jakarta.validation.constraints.Size;
import lombok.Builder;

@Builder
public record UpdateFirmwareRequest(
        Boolean isGeneric,

        @Size(max = 1000, message = "Description must not exceed 1000 characters")
        String description
) {}
