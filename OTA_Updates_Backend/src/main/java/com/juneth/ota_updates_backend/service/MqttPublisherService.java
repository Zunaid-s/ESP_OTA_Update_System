package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.response.UpdateNotificationPayload;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.integration.mqtt.support.MqttHeaders;
import org.springframework.integration.support.MessageBuilder;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.UUID;

/**
 * Publishes outbound OTA notifications over MQTT.
 *
 * <p>All notifications are sent individually to {@code ota/{device_id}/notify} with QoS 1
 * (configurable via {@code app.mqtt.qos}). Group rollouts fan out to every compatible target node.</p>
 */
@Service
@Slf4j
public class MqttPublisherService {

    private final ObjectProvider<MessageChannel> mqttOutboundChannelProvider;
    private final ObjectMapper objectMapper;
    private final boolean mqttEnabled;
    private final int qos;

    public MqttPublisherService(
            @Qualifier("mqttOutboundChannel") ObjectProvider<MessageChannel> mqttOutboundChannelProvider,
            ObjectMapper objectMapper,
            @Value("${app.mqtt.enabled:true}") boolean mqttEnabled,
            @Value("${app.mqtt.qos:1}") int qos) {
        this.mqttOutboundChannelProvider = mqttOutboundChannelProvider;
        this.objectMapper = objectMapper;
        this.mqttEnabled = mqttEnabled;
        this.qos = qos;
    }

    public UpdateNotificationPayload buildPayload(UpdateAssignment assignment) {
        FirmwareImage firmware = assignment.getFirmwareImage();
        return UpdateNotificationPayload.builder()
                .assignmentId(assignment.getId())
                .firmwareImageId(firmware.getId())
                .version(firmware.getVersion())
                .chipTypeName(firmware.getChipType().getName())
                .fileSize(firmware.getFileSize())
                .checksum(firmware.getChecksum())
                .signature(firmware.getSignature())
                .build();
    }

    public void publishToDevices(Collection<UUID> deviceIds, UpdateNotificationPayload payload) {
        for (UUID deviceId : deviceIds) {
            publishDeviceUpdate(deviceId, payload);
        }
    }

    public void publishDeviceUpdate(UUID deviceId, UpdateNotificationPayload payload) {
        if (!mqttEnabled) {
            log.debug("MQTT publishing disabled; skipping notification for device {}", deviceId);
            return;
        }

        MessageChannel channel = mqttOutboundChannelProvider.getIfAvailable();
        if (channel == null) {
            log.warn("MQTT outbound channel is unavailable; skipping notification for device {}", deviceId);
            return;
        }

        String topic = MqttTopics.deviceNotify(deviceId);
        try {
            String json = objectMapper.writeValueAsString(payload);
            Message<String> message = MessageBuilder.withPayload(json)
                    .setHeader(MqttHeaders.TOPIC, topic)
                    .setHeader(MqttHeaders.QOS, qos)
                    .setHeader(MqttHeaders.RETAINED, false)
                    .build();
            channel.send(message);
            log.info("Published MQTT update notification to topic '{}' (QoS {}, assignmentId={})",
                    topic, qos, payload.assignmentId());
        } catch (Exception ex) {
            log.error("Failed to publish MQTT notification to topic '{}' for assignment {}",
                    topic, payload.assignmentId(), ex);
        }
    }
}
