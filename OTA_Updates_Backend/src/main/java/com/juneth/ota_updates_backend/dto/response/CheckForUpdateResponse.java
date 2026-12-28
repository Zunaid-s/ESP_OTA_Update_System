package com.juneth.ota_updates_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.util.UUID;

/**
 * Response returned by {@code GET /api/nodes/check-for-update}.
 *
 * <p>When no compatible pending update exists, only {@code {"updateAvailable": false}} is serialized.</p>
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CheckForUpdateResponse(
        boolean updateAvailable,
        UUID assignmentId,
        UUID firmwareImageId,
        String version,
        String chipTypeName,
        Long fileSize,
        String checksum,
        String signature,
        String description
) {
    public static CheckForUpdateResponse noUpdate() {
        return CheckForUpdateResponse.builder()
                .updateAvailable(false)
                .build();
    }
}
