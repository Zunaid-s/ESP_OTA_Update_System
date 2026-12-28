package com.juneth.ota_updates_backend.dto.request;

import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import lombok.Builder;

import java.util.UUID;

/**
 * Inbound JSON message published by a node to {@code ota/{device_id}/progress}.
 *
 * <p>Carries {@code apiKey} for per-message device authentication before delegating to
 * {@link RecordUpdateProgressRequest} / {@code UpdateHistoryService.recordProgress(...)}.</p>
 */
@Builder
public record MqttProgressMessage(
        String apiKey,
        UUID assignmentId,
        UUID firmwareImageId,
        UpdateHistoryStatus status,
        String previousVersion,
        String newVersion,
        String errorMessage,
        Boolean abandonPrevious
) {
    public RecordUpdateProgressRequest toProgressRequest() {
        return RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentId)
                .firmwareImageId(firmwareImageId)
                .status(status)
                .previousVersion(previousVersion)
                .newVersion(newVersion)
                .errorMessage(errorMessage)
                .abandonPrevious(abandonPrevious)
                .build();
    }
}
