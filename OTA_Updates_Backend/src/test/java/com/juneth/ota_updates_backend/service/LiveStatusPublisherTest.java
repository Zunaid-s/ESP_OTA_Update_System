package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.response.LiveStatusEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LiveStatusPublisherTest {

    @Test
    @DisplayName("Broadcasts update progress to global, device, and assignment topics")
    void shouldBroadcastProgressEventToExpectedTopics() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        LiveStatusPublisher publisher = new LiveStatusPublisher(template);

        UUID deviceId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        LiveStatusEvent event = LiveStatusEvent.builder()
                .eventType(LiveStatusEvent.EventType.UPDATE_PROGRESS)
                .deviceId(deviceId)
                .assignmentId(assignmentId)
                .status("DOWNLOADING")
                .timestamp(LocalDateTime.now())
                .build();

        publisher.publishAfterCommit(event);

        verify(template).convertAndSend("/topic/updates", event);
        verify(template).convertAndSend("/topic/devices/" + deviceId, event);
        verify(template).convertAndSend("/topic/assignments/" + assignmentId, event);
        verifyNoMoreInteractions(template);
    }

    @Test
    @DisplayName("Broadcasts pairing events to global, device, and pairing tempId topics")
    void shouldBroadcastPairingEvent() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        LiveStatusPublisher publisher = new LiveStatusPublisher(template);

        UUID deviceId = UUID.randomUUID();
        LiveStatusEvent event = LiveStatusEvent.builder()
                .eventType(LiveStatusEvent.EventType.PAIRING_STATUS)
                .tempId("ABCD1234")
                .deviceId(deviceId)
                .status("CLAIMED")
                .timestamp(LocalDateTime.now())
                .build();

        publisher.publishAfterCommit(event);

        verify(template).convertAndSend("/topic/updates", event);
        verify(template).convertAndSend("/topic/devices/" + deviceId, event);
        verify(template).convertAndSend("/topic/pairing/ABCD1234", event);
        verifyNoMoreInteractions(template);
    }

    @Test
    @DisplayName("Swallows broker exceptions without propagating to callers")
    void shouldHandleSendFailureGracefully() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        doThrow(new RuntimeException("broker down"))
                .when(template).convertAndSend(anyString(), any(Object.class));

        LiveStatusPublisher publisher = new LiveStatusPublisher(template);
        LiveStatusEvent event = LiveStatusEvent.builder()
                .eventType(LiveStatusEvent.EventType.DEVICE_STATUS)
                .deviceId(UUID.randomUUID())
                .status("ACTIVE")
                .build();

        assertThatCode(() -> publisher.publishAfterCommit(event)).doesNotThrowAnyException();
    }
}
