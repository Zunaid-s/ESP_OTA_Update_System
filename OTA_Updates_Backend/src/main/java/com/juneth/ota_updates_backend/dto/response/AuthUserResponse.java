package com.juneth.ota_updates_backend.dto.response;

import lombok.Builder;

@Builder
public record AuthUserResponse(
        String username,
        String role,
        boolean authenticated
) {}
