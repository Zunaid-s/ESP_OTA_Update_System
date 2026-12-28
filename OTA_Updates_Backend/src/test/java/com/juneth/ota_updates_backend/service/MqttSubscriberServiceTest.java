package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.request.RecordUpdateProgressRequest;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.integration.mqtt.support.MqttHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MqttSubscriberServiceTest {

    private DeviceRepository deviceRepository;
    private UpdateHistoryService updateHistoryService;
    private LiveStatusPublisher liveStatusPublisher;
    private MqttSubscriberService subscriberService;

    private UUID deviceId;
    private Device device;

    @BeforeEach
    void setup() {
        deviceRepository = mock(DeviceRepository.class);
        updateHistoryService = mock(UpdateHistoryService.class);
        liveStatusPublisher = mock(LiveStatusPublisher.class);
        subscriberService = new MqttSubscriberService(deviceRepository, updateHistoryService, liveStatusPublisher, new ObjectMapper());

        deviceId = UUID.randomUUID();
        device = Device.builder()
                .id(deviceId)
                .name("Sensor-1")
                .apiKey("secret-key-1")
                .status(DeviceStatus.PAIRED)
                .archived(false)
                .build();
    }

    @Test
    @DisplayName("Should parse valid topics and reject malformed ones")
    void shouldParseTopics() {
        String progressTopic = MqttTopics.deviceProgress(deviceId);
        String statusTopic = MqttTopics.deviceStatus(deviceId);

        assertThat(MqttTopics.extractDeviceId(progressTopic)).contains(deviceId);
        assertThat(MqttTopics.isProgressTopic(progressTopic)).isTrue();
        assertThat(MqttTopics.isStatusTopic(progressTopic)).isFalse();

        assertThat(MqttTopics.extractDeviceId(statusTopic)).contains(deviceId);
        assertThat(MqttTopics.isStatusTopic(statusTopic)).isTrue();
        assertThat(MqttTopics.isProgressTopic(statusTopic)).isFalse();

        assertThat(MqttTopics.extractDeviceId("ota/not-a-uuid/progress")).isEmpty();
        assertThat(MqttTopics.extractDeviceId("wrong/topic/format")).isEmpty();
    }

    @Test
    @DisplayName("Should authenticate apiKey and delegate valid progress message")
    void shouldDelegateValidProgressMessage() {
        UUID assignmentId = UUID.randomUUID();
        UUID firmwareId = UUID.randomUUID();
        when(updateHistoryService.resolveDevice("secret-key-1")).thenReturn(device);

        String payload = """
                {
                  "apiKey": "secret-key-1",
                  "assignmentId": "%s",
                  "firmwareImageId": "%s",
                  "status": "STARTED",
                  "previousVersion": "1.0.0",
                  "newVersion": "1.1.0"
                }
                """.formatted(assignmentId, firmwareId);

        Message<String> message = MessageBuilder.withPayload(payload)
                .setHeader(MqttHeaders.RECEIVED_TOPIC, MqttTopics.deviceProgress(deviceId))
                .build();

        subscriberService.handleInboundMessage(message);

        ArgumentCaptor<RecordUpdateProgressRequest> captor = ArgumentCaptor.forClass(RecordUpdateProgressRequest.class);
        verify(updateHistoryService).recordProgress(captor.capture(), eq(device));
        assertThat(captor.getValue().assignmentId()).isEqualTo(assignmentId);
        assertThat(captor.getValue().firmwareImageId()).isEqualTo(firmwareId);
        assertThat(captor.getValue().status()).isEqualTo(UpdateHistoryStatus.STARTED);
        assertThat(captor.getValue().newVersion()).isEqualTo("1.1.0");
    }

    @Test
    @DisplayName("Should reject progress message with missing or mismatched apiKey")
    void shouldRejectInvalidApiKey() {
        String missingKey = """
                {"status":"STARTED"}
                """;
        subscriberService.handleProgressMessage(MqttTopics.deviceProgress(deviceId), missingKey);
        verify(updateHistoryService, never()).recordProgress(any(), any());

        Device otherDevice = Device.builder().id(UUID.randomUUID()).apiKey("other-key").build();
        when(updateHistoryService.resolveDevice("other-key")).thenReturn(otherDevice);

        String wrongDeviceKey = """
                {"apiKey":"other-key","status":"STARTED"}
                """;
        subscriberService.handleProgressMessage(MqttTopics.deviceProgress(deviceId), wrongDeviceKey);
        verify(updateHistoryService, never()).recordProgress(any(), any());
    }

    @Test
    @DisplayName("Should ignore archived device and swallow malformed JSON or invalid transitions")
    void shouldHandleBadInputsGracefully() {
        device.setArchived(true);
        when(updateHistoryService.resolveDevice("secret-key-1")).thenReturn(device);

        String payload = """
                {"apiKey":"secret-key-1","status":"STARTED"}
                """;
        subscriberService.handleProgressMessage(MqttTopics.deviceProgress(deviceId), payload);
        verify(updateHistoryService, never()).recordProgress(any(), any());

        assertThatCode(() -> subscriberService.handleProgressMessage(
                MqttTopics.deviceProgress(deviceId), "{not valid json"))
                .doesNotThrowAnyException();

        assertThatCode(() -> subscriberService.handleProgressMessage(
                MqttTopics.deviceProgress(deviceId), "null"))
                .doesNotThrowAnyException();

        assertThatCode(() -> subscriberService.handleStatusMessage(
                MqttTopics.deviceStatus(deviceId), "null"))
                .doesNotThrowAnyException();

        device.setArchived(false);
        when(updateHistoryService.recordProgress(any(), eq(device)))
                .thenThrow(new InvalidOperationException("Invalid transition"));
        assertThatCode(() -> subscriberService.handleProgressMessage(
                MqttTopics.deviceProgress(deviceId), payload))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Should update device status, version, and lastSeenAt on valid status message")
    void shouldUpdateDeviceOnStatusMessage() {
        when(updateHistoryService.resolveDevice("secret-key-1")).thenReturn(device);

        String payload = """
                {
                  "apiKey": "secret-key-1",
                  "macAddress": "AA:BB:CC:DD:EE:FF",
                  "currentFirmwareVersion": "1.2.0",
                  "status": "ACTIVE",
                  "freeHeap": 145000,
                  "rssi": -58
                }
                """;

        Message<byte[]> message = MessageBuilder.withPayload(payload.getBytes())
                .setHeader(MqttHeaders.RECEIVED_TOPIC, MqttTopics.deviceStatus(deviceId))
                .build();

        subscriberService.handleInboundMessage(message);

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.ACTIVE);
        assertThat(device.getCurrentFirmwareVersion()).isEqualTo("1.2.0");
        assertThat(device.getLastSeenAt()).isNotNull();
        verify(deviceRepository).save(device);
        verify(liveStatusPublisher).publishAfterCommit(any());
    }
}
