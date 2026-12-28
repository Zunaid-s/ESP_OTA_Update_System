package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.response.UpdateNotificationPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.integration.mqtt.support.MqttHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MqttPublisherServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private UpdateNotificationPayload samplePayload() {
        return UpdateNotificationPayload.builder()
                .assignmentId(UUID.randomUUID())
                .firmwareImageId(UUID.randomUUID())
                .version("2.0.0")
                .chipTypeName("NodeMCU-32S")
                .fileSize(2048L)
                .checksum("a".repeat(64))
                .signature("VALID_SIG")
                .build();
    }

    @Test
    @DisplayName("Should format individual notify and progress topics")
    void shouldFormatDeviceTopics() {
        UUID deviceId = UUID.randomUUID();
        assertThat(MqttTopics.deviceNotify(deviceId)).isEqualTo("ota/" + deviceId + "/notify");
        assertThat(MqttTopics.deviceProgress(deviceId)).isEqualTo("ota/" + deviceId + "/progress");
    }

    @Test
    @DisplayName("Should publish JSON payload to ota/{device_id}/notify with QoS 1 and retained=false")
    @SuppressWarnings("unchecked")
    void shouldPublishDeviceUpdateWithQos1() throws Exception {
        MessageChannel channel = mock(MessageChannel.class);
        ObjectProvider<MessageChannel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(channel);
        when(channel.send(any(Message.class))).thenReturn(true);

        MqttPublisherService service = new MqttPublisherService(provider, objectMapper, true, 1);
        UUID deviceId = UUID.randomUUID();
        UpdateNotificationPayload payload = samplePayload();

        service.publishDeviceUpdate(deviceId, payload);

        ArgumentCaptor<Message<String>> captor = ArgumentCaptor.forClass(Message.class);
        verify(channel).send(captor.capture());

        Message<String> sent = captor.getValue();
        assertThat(sent.getHeaders().get(MqttHeaders.TOPIC)).isEqualTo("ota/" + deviceId + "/notify");
        assertThat(sent.getHeaders().get(MqttHeaders.QOS)).isEqualTo(1);
        assertThat(sent.getHeaders().get(MqttHeaders.RETAINED)).isEqualTo(false);

        JsonNode json = objectMapper.readTree(sent.getPayload());
        assertThat(json.get("assignmentId").asText()).isEqualTo(payload.assignmentId().toString());
        assertThat(json.get("firmwareImageId").asText()).isEqualTo(payload.firmwareImageId().toString());
        assertThat(json.get("version").asText()).isEqualTo("2.0.0");
        assertThat(json.get("chipTypeName").asText()).isEqualTo("NodeMCU-32S");
        assertThat(json.get("fileSize").asLong()).isEqualTo(2048L);
        assertThat(json.get("checksum").asText()).isEqualTo("a".repeat(64));
        assertThat(json.get("signature").asText()).isEqualTo("VALID_SIG");
    }

    @Test
    @DisplayName("Should fan out group notifications to each individual device topic")
    @SuppressWarnings("unchecked")
    void shouldFanOutToIndividualDevices() {
        MessageChannel channel = mock(MessageChannel.class);
        ObjectProvider<MessageChannel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(channel);
        when(channel.send(any(Message.class))).thenReturn(true);

        MqttPublisherService service = new MqttPublisherService(provider, objectMapper, true, 1);
        UUID device1 = UUID.randomUUID();
        UUID device2 = UUID.randomUUID();
        UpdateNotificationPayload payload = samplePayload();

        service.publishToDevices(List.of(device1, device2), payload);

        ArgumentCaptor<Message<String>> captor = ArgumentCaptor.forClass(Message.class);
        verify(channel, times(2)).send(captor.capture());

        List<String> topics = captor.getAllValues().stream()
                .map(m -> (String) m.getHeaders().get(MqttHeaders.TOPIC))
                .toList();
        assertThat(topics).containsExactly(
                "ota/" + device1 + "/notify",
                "ota/" + device2 + "/notify"
        );
    }

    @Test
    @DisplayName("Should skip publishing when MQTT is disabled")
    @SuppressWarnings("unchecked")
    void shouldSkipWhenDisabled() {
        MessageChannel channel = mock(MessageChannel.class);
        ObjectProvider<MessageChannel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(channel);

        MqttPublisherService service = new MqttPublisherService(provider, objectMapper, false, 1);
        service.publishDeviceUpdate(UUID.randomUUID(), samplePayload());

        verifyNoInteractions(channel);
    }

    @Test
    @DisplayName("Should swallow broker send failures without throwing")
    @SuppressWarnings("unchecked")
    void shouldHandleBrokerFailureGracefully() {
        MessageChannel channel = mock(MessageChannel.class);
        ObjectProvider<MessageChannel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(channel);
        when(channel.send(any(Message.class))).thenThrow(new RuntimeException("Broker unavailable"));

        MqttPublisherService service = new MqttPublisherService(provider, objectMapper, true, 1);
        assertThatCode(() -> service.publishDeviceUpdate(UUID.randomUUID(), samplePayload()))
                .doesNotThrowAnyException();
    }
}
