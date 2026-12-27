package com.juneth.ota_updates_backend.dto.request;

import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

import java.util.UUID;

/**
 * Progress report sent by a node to record an update step.
 *
 * <p>Resolution of the target device is done from the API key passed via
 * {@code X-Device-Api-Key} header, not from the payload body. This prevents anyone
 * from posting history for a device they cannot authenticate as.</p>
 *
 * <p>The flag {@code abandonPrevious} controls whether a new {@code STARTED} report
 * closes the device's open history row (marking it {@code FAILED} with "interrupted
 * — node restarted mid-update"} before opening a new one. Defaults to {@code false}
 * so the existing behaviour is unchanged.</p>
 */
@Builder
public record RecordUpdateProgressRequest(

        UUID assignmentId,

        UUID firmwareImageId,

        @NotNull(message = "Status is required")
        UpdateHistoryStatus status,

        String previousVersion,

        String newVersion,

        String errorMessage,

        Boolean abandonPrevious
) {
    public boolean isAbandonPrevious() {
        return Boolean.TRUE.equals(abandonPrevious);
    }
}
