package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.response.LiveStatusEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Broadcasts real-time OTA progress, assignment status, device heartbeat, and pairing events
 * over STOMP/WebSocket.
 *
 * <p>Topics:</p>
 * <ul>
 *   <li>{@code /topic/updates} — global stream of all live events</li>
 *   <li>{@code /topic/devices/{deviceId}} — per-device events</li>
 *   <li>{@code /topic/assignments/{assignmentId}} — per-assignment events</li>
 *   <li>{@code /topic/pairing/{tempId}} — pairing claim notifications</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LiveStatusPublisher {

    public static final String TOPIC_UPDATES = "/topic/updates";

    private final SimpMessagingTemplate messagingTemplate;

    public void publishAfterCommit(LiveStatusEvent event) {
        if (event == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(event);
                }
            });
        } else {
            dispatch(event);
        }
    }

    private void dispatch(LiveStatusEvent event) {
        send(TOPIC_UPDATES, event);

        if (event.deviceId() != null) {
            send("/topic/devices/" + event.deviceId(), event);
        }
        if (event.assignmentId() != null) {
            send("/topic/assignments/" + event.assignmentId(), event);
        }
        if (event.tempId() != null && !event.tempId().isBlank()) {
            send("/topic/pairing/" + event.tempId(), event);
        }
    }

    private void send(String destination, LiveStatusEvent event) {
        try {
            messagingTemplate.convertAndSend(destination, event);
        } catch (Exception ex) {
            log.warn("Failed to broadcast WebSocket event {} to '{}': {}",
                    event.eventType(), destination, ex.getMessage());
        }
    }
}
