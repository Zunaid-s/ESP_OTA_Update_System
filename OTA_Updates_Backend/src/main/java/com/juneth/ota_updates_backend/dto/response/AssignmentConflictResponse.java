package com.juneth.ota_updates_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.util.List;
import java.util.UUID;

/**
 * Returned with HTTP 409 when an update assignment collides with existing active
 * assignments, or leaves members of a target group without matching firmware.
 *
 * <p>No assignment is created by this response. The caller reads the report — every busy
 * board and every board with no compatible firmware — and repeats the request with the
 * confirmation flags named in {@code requiredConfirmations}.</p>
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AssignmentConflictResponse(
        int status,
        String error,
        String message,
        String path,
        boolean overridePossible,
        List<BusyAssignment> busyAssignments,
        List<UncoveredDevice> uncoveredDevices,
        long compatibleDeviceCount,
        List<String> requiredConfirmations
) {

    public static final String CONFIRM_OVERRIDE = "OVERRIDE_BUSY";
    public static final String CONFIRM_UNCOVERED = "UNCOVERED_BOARDS";

    /**
     * Fills in the HTTP envelope fields once the request path is known.
     */
    public AssignmentConflictResponse forRequest(String requestPath) {
        return new AssignmentConflictResponse(
                409,
                "Conflict",
                message,
                requestPath,
                overridePossible,
                busyAssignments,
                uncoveredDevices,
                compatibleDeviceCount,
                requiredConfirmations
        );
    }

    /**
     * An active assignment that already covers a target the caller wants to update.
     */
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BusyAssignment(
            UUID deviceId,
            String deviceName,
            String chipTypeName,
            UUID assignmentId,
            String assignmentStatus,
            String firmwareVersion,
            String source
    ) {}

    /**
     * A group member whose chip type has no firmware image matching this rollout.
     */
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UncoveredDevice(
            UUID deviceId,
            String deviceName,
            String chipTypeName
    ) {}
}
