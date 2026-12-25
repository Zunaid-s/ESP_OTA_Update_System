package com.juneth.ota_updates_backend.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

import java.util.UUID;

/**
 * Schedules a firmware rollout for exactly one device or exactly one device group.
 *
 * <p>The two confirmation flags carry the caller's decisions when the first attempt
 * answered 409 with an {@code AssignmentConflictResponse}:</p>
 * <ul>
 *   <li>{@code confirmOverride} — replace the busy PENDING assignments listed in that
 *       report. Only PENDING assignments can be replaced; an IN_PROGRESS one is never
 *       overridden, so a report naming one cannot be confirmed.</li>
 *   <li>{@code confirmUncoveredBoards} — proceed with a group rollout even though some
 *       members have no firmware matching their chip type. Those members are skipped.</li>
 * </ul>
 */
@Builder
public record CreateUpdateAssignmentRequest(
        UUID deviceId,

        UUID groupId,

        @NotNull(message = "Firmware image ID is required")
        UUID firmwareImageId,

        Boolean confirmOverride,

        Boolean confirmUncoveredBoards
) {
    @AssertTrue(message = "Either deviceId or groupId must be provided, but not both")
    public boolean isValidTarget() {
        return (deviceId != null && groupId == null) || (deviceId == null && groupId != null);
    }

    public boolean isConfirmOverride() {
        return Boolean.TRUE.equals(confirmOverride);
    }

    public boolean isConfirmUncoveredBoards() {
        return Boolean.TRUE.equals(confirmUncoveredBoards);
    }
}
