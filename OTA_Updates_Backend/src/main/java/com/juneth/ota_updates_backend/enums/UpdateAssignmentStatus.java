package com.juneth.ota_updates_backend.enums;

public enum UpdateAssignmentStatus {
    PENDING,                // Update queued, not yet sent to device
    IN_PROGRESS,            // Device is downloading/applying update
    COMPLETED,              // Every expected device reported success
    PARTIALLY_COMPLETED,    // Some devices succeeded, others failed or never reported
    FAILED,                 // No device succeeded
    ROLLED_BACK,            // Every device reverted to its previous version
    CANCELLED               // Assignment withdrawn before any node picked it up (audit kept)
}
