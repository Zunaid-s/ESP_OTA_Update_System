package com.juneth.ota_updates_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * What actually happened on a rollout, per device.
 *
 * <p>Counts come from the frozen target set captured when the assignment was created, so a
 * device that joined or left the group mid-rollout never distorts the result.</p>
 *
 * <p>When a rollout lands on {@code PARTIALLY_COMPLETED} the response names the nodes that
 * did not update and offers the three ways to settle it: retry the failures as one batch,
 * leave them as they are, or update them one at a time.</p>
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AssignmentOutcomeResponse(
        UUID assignmentId,
        String assignmentStatus,
        String target,
        String firmwareVersion,
        String chipTypeName,
        long expectedCount,
        long succeededCount,
        long failedCount,
        long rolledBackCount,
        long notReportedCount,
        List<DeviceOutcome> devices,
        List<String> options
) {

    public static final String OPTION_RETRY_FAILED = "RETRY_FAILED";
    public static final String OPTION_LEAVE_AS_IS = "LEAVE_AS_IS";
    public static final String OPTION_UPDATE_INDIVIDUALLY = "UPDATE_INDIVIDUALLY";

    /** A device that never reported is reported as such rather than assumed to have failed. */
    public static final String NOT_REPORTED = "NOT_REPORTED";

    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DeviceOutcome(
            UUID deviceId,
            String deviceName,
            String chipTypeName,
            String status,
            String previousVersion,
            String newVersion,
            String errorMessage,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            boolean deviceArchived
    ) {}
}
