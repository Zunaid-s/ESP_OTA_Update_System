package com.juneth.ota_updates_backend.exception;

import com.juneth.ota_updates_backend.dto.response.AssignmentConflictResponse;

/**
 * Thrown when an update assignment collides with existing active assignments or
 * leaves group members without matching firmware.
 *
 * <p>Carries the full {@link AssignmentConflictResponse} built by the service so the
 * caller can see every busy board and every uncovered board before deciding whether to
 * confirm the request. Maps to HTTP 409 Conflict.</p>
 */
public class AssignmentConflictException extends RuntimeException {

    private final AssignmentConflictResponse conflictReport;

    public AssignmentConflictException(AssignmentConflictResponse conflictReport) {
        super(conflictReport.message());
        this.conflictReport = conflictReport;
    }

    public AssignmentConflictResponse getConflictReport() {
        return conflictReport;
    }
}
