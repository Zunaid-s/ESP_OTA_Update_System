package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.request.MqttProgressMessage;
import com.juneth.ota_updates_backend.dto.request.MqttStatusMessage;
import com.juneth.ota_updates_backend.dto.response.LiveStatusEvent;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.integration.mqtt.support.MqttHeaders;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Handles inbound MQTT messages from ESP32 nodes on:
 * <ul>
 *   <li>{@code ota/{device_id}/progress} — OTA step progression reports</li>
 *   <li>{@code ota/{device_id}/status} — heartbeat & telemetry status reports</li>
 * </ul>
 *
 * <p>Every inbound message must include a valid {@code apiKey} matching the {@code device_id}
 * in the topic before any state is modified.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MqttSubscriberService {

    private final DeviceRepository deviceRepository;
    private final UpdateHistoryService updateHistoryService;
    private final LiveStatusPublisher liveStatusPublisher;
    private final ObjectMapper objectMapper;

    public void handleInboundMessage(Message<?> message) {
        String topic = message.getHeaders().get(MqttHeaders.RECEIVED_TOPIC, String.class);
        Object rawPayload = message.getPayload();
        String payload = rawPayload instanceof byte[] bytes
                ? new String(bytes, StandardCharsets.UTF_8)
                : String.valueOf(rawPayload);

        if (MqttTopics.isProgressTopic(topic)) {
            handleProgressMessage(topic, payload);
        } else if (MqttTopics.isStatusTopic(topic)) {
            handleStatusMessage(topic, payload);
        } else {
            log.warn("Ignoring MQTT message on unexpected topic '{}'", topic);
        }
    }

    public void handleProgressMessage(String topic, String jsonPayload) {
        Optional<UUID> deviceIdOpt = MqttTopics.extractDeviceId(topic);
        if (deviceIdOpt.isEmpty()) {
            log.warn("Ignoring progress message with invalid topic '{}'", topic);
            return;
        }
        UUID deviceId = deviceIdOpt.get();

        MqttProgressMessage progress;
        try {
            progress = objectMapper.readValue(jsonPayload, MqttProgressMessage.class);
        } catch (Exception ex) {
            log.warn("Ignoring malformed MQTT progress payload on topic '{}': {}", topic, ex.getMessage());
            return;
        }
        if (progress == null) {
            log.warn("Ignoring empty/null MQTT progress payload on topic '{}'", topic);
            return;
        }

        Device device = authenticateDevice(deviceId, progress.apiKey(), topic);
        if (device == null) {
            return;
        }

        try {
            updateHistoryService.recordProgress(progress.toProgressRequest(), device);
            log.info("Recorded MQTT progress '{}' for device {} (assignment={})",
                    progress.status(), deviceId, progress.assignmentId());
        } catch (ResourceNotFoundException | InvalidOperationException ex) {
            log.warn("Rejected MQTT progress on topic '{}': {}", topic, ex.getMessage());
        } catch (Exception ex) {
            log.error("Unexpected error processing MQTT progress on topic '{}'", topic, ex);
        }
    }

    public void handleStatusMessage(String topic, String jsonPayload) {
        Optional<UUID> deviceIdOpt = MqttTopics.extractDeviceId(topic);
        if (deviceIdOpt.isEmpty()) {
            log.warn("Ignoring status message with invalid topic '{}'", topic);
            return;
        }
        UUID deviceId = deviceIdOpt.get();

        MqttStatusMessage statusMessage;
        try {
            statusMessage = objectMapper.readValue(jsonPayload, MqttStatusMessage.class);
        } catch (Exception ex) {
            log.warn("Ignoring malformed MQTT status payload on topic '{}': {}", topic, ex.getMessage());
            return;
        }
        if (statusMessage == null) {
            log.warn("Ignoring empty/null MQTT status payload on topic '{}'", topic);
            return;
        }

        Device device = authenticateDevice(deviceId, statusMessage.apiKey(), topic);
        if (device == null) {
            return;
        }

        device.setLastSeenAt(LocalDateTime.now());
        if (statusMessage.currentFirmwareVersion() != null && !statusMessage.currentFirmwareVersion().isBlank()) {
            device.setCurrentFirmwareVersion(statusMessage.currentFirmwareVersion());
        }
        if (statusMessage.status() != null) {
            device.setStatus(statusMessage.status());
        }
        deviceRepository.save(device);
        log.info("Updated status for device {} via MQTT (status={}, version={}, freeHeap={}, rssi={})",
                deviceId, device.getStatus(), device.getCurrentFirmwareVersion(),
                statusMessage.freeHeap(), statusMessage.rssi());

        liveStatusPublisher.publishAfterCommit(LiveStatusEvent.builder()
                .eventType(LiveStatusEvent.EventType.DEVICE_STATUS)
                .deviceId(device.getId())
                .deviceName(device.getName())
                .version(device.getCurrentFirmwareVersion())
                .status(device.getStatus().name())
                .freeHeap(statusMessage.freeHeap())
                .rssi(statusMessage.rssi())
                .timestamp(LocalDateTime.now())
                .build());
    }

    private Device authenticateDevice(UUID topicDeviceId, String apiKey, String topic) {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("Rejected MQTT message on topic '{}': missing apiKey", topic);
            return null;
        }

        Device device = updateHistoryService.resolveDevice(apiKey);
        if (device == null) {
            log.warn("Rejected MQTT message on topic '{}': unrecognized apiKey", topic);
            return null;
        }

        if (!device.getId().equals(topicDeviceId)) {
            log.warn("Rejected MQTT message on topic '{}': apiKey does not match topic deviceId {}",
                    topic, topicDeviceId);
            return null;
        }

        if (device.isArchived()) {
            log.warn("Ignoring MQTT message on topic '{}': device {} is archived", topic, topicDeviceId);
            return null;
        }

        return device;
    }
}
