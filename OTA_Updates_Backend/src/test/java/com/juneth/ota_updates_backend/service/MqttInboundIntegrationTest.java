package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.entity.UpdateAssignmentTarget;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentTargetRepository;
import com.juneth.ota_updates_backend.repository.UpdateHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.mqtt.enabled=false")
class MqttInboundIntegrationTest {

    @Autowired
    private MqttSubscriberService mqttSubscriberService;

    @Autowired
    private UpdateAssignmentService updateAssignmentService;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private FirmwareImageRepository firmwareImageRepository;

    @Autowired
    private UpdateAssignmentRepository updateAssignmentRepository;

    @Autowired
    private UpdateAssignmentTargetRepository targetRepository;

    @Autowired
    private UpdateHistoryRepository historyRepository;

    private Device device;
    private FirmwareImage firmware;
    private UUID assignmentId;

    private String randomMac() {
        return String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256));
    }

    @BeforeEach
    void setup() {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        device = deviceRepository.saveAndFlush(Device.builder()
                .name("Inbound-Node-" + suffix)
                .chipType(chipType)
                .macAddress(randomMac())
                .apiKey("inbound-key-" + suffix)
                .currentFirmwareVersion("1.0.0")
                .status(DeviceStatus.PAIRED)
                .build());

        firmware = firmwareImageRepository.saveAndFlush(FirmwareImage.builder()
                .version("2.0.0-" + suffix)
                .chipType(chipType)
                .fileName("fw-" + suffix + ".bin")
                .filePath("/tmp/fw-" + suffix + ".bin")
                .fileSize(4096L)
                .checksum("c".repeat(64))
                .signature("SIGNED")
                .isGeneric(false)
                .build());

        assignmentId = updateAssignmentService.createAssignment(CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .firmwareImageId(firmware.getId())
                .build()).id();
    }

    private String progressJson(String apiKey, UpdateHistoryStatus status, String newVersion) {
        return """
                {
                  "apiKey": "%s",
                  "assignmentId": "%s",
                  "firmwareImageId": "%s",
                  "status": "%s",
                  "previousVersion": "1.0.0",
                  "newVersion": "%s"
                }
                """.formatted(apiKey, assignmentId, firmware.getId(), status.name(), newVersion);
    }

    @Test
    @DisplayName("Full MQTT progression updates target snapshot, assignment status, device version and lastSeenAt")
    void shouldDriveFullProgressionToCompleted() {
        String topic = MqttTopics.deviceProgress(device.getId());

        mqttSubscriberService.handleProgressMessage(topic, progressJson(device.getApiKey(), UpdateHistoryStatus.STARTED, firmware.getVersion()));
        assertThat(updateAssignmentRepository.findById(assignmentId).orElseThrow().getStatus())
                .isEqualTo(UpdateAssignmentStatus.IN_PROGRESS);

        mqttSubscriberService.handleProgressMessage(topic, progressJson(device.getApiKey(), UpdateHistoryStatus.DOWNLOADING, firmware.getVersion()));
        mqttSubscriberService.handleProgressMessage(topic, progressJson(device.getApiKey(), UpdateHistoryStatus.DOWNLOADED, firmware.getVersion()));
        mqttSubscriberService.handleProgressMessage(topic, progressJson(device.getApiKey(), UpdateHistoryStatus.APPLYING, firmware.getVersion()));
        mqttSubscriberService.handleProgressMessage(topic, progressJson(device.getApiKey(), UpdateHistoryStatus.SUCCESS, firmware.getVersion()));

        UpdateAssignment assignment = updateAssignmentRepository.findById(assignmentId).orElseThrow();
        assertThat(assignment.getStatus()).isEqualTo(UpdateAssignmentStatus.COMPLETED);

        UpdateAssignmentTarget target = targetRepository.findByUpdateAssignmentIdAndDeviceId(assignmentId, device.getId()).orElseThrow();
        assertThat(target.getLastReportedStatus()).isEqualTo(UpdateHistoryStatus.SUCCESS);

        Device reloaded = deviceRepository.findById(device.getId()).orElseThrow();
        assertThat(reloaded.getCurrentFirmwareVersion()).isEqualTo(firmware.getVersion());
        assertThat(reloaded.getLastSeenAt()).isNotNull();

        assertThat(historyRepository.findByUpdateAssignmentIdOrderByCreatedAtDesc(assignmentId)).hasSize(1);
    }

    @Test
    @DisplayName("MQTT status message updates device status, firmware version, and lastSeenAt")
    void shouldPersistDeviceStatusReport() {
        String topic = MqttTopics.deviceStatus(device.getId());
        String payload = """
                {
                  "apiKey": "%s",
                  "macAddress": "%s",
                  "currentFirmwareVersion": "1.5.0",
                  "status": "ACTIVE",
                  "freeHeap": 120000,
                  "rssi": -62
                }
                """.formatted(device.getApiKey(), device.getMacAddress());

        mqttSubscriberService.handleStatusMessage(topic, payload);

        Device reloaded = deviceRepository.findById(device.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(DeviceStatus.ACTIVE);
        assertThat(reloaded.getCurrentFirmwareVersion()).isEqualTo("1.5.0");
        assertThat(reloaded.getLastSeenAt()).isNotNull();
    }

    @Test
    @DisplayName("MQTT message with wrong apiKey does not mutate assignment or device state")
    void shouldIgnoreUnauthorizedMqttMessages() {
        String topic = MqttTopics.deviceProgress(device.getId());
        mqttSubscriberService.handleProgressMessage(topic, progressJson("wrong-key", UpdateHistoryStatus.STARTED, firmware.getVersion()));

        assertThat(updateAssignmentRepository.findById(assignmentId).orElseThrow().getStatus())
                .isEqualTo(UpdateAssignmentStatus.PENDING);
        assertThat(historyRepository.findByUpdateAssignmentIdOrderByCreatedAtDesc(assignmentId)).isEmpty();
    }
}
