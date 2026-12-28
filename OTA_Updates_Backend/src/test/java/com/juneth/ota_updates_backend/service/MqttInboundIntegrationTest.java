package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.config.MqttTopics;
import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.dto.request.RecordUpdateProgressRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.entity.UpdateAssignmentTarget;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
@TestPropertySource(properties = "app.mqtt.enabled=false")
class MqttInboundIntegrationTest {

    @Autowired
    private MqttSubscriberService mqttSubscriberService;

    @Autowired
    private UpdateHistoryService updateHistoryService;

    @Autowired
    private UpdateAssignmentService updateAssignmentService;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceGroupRepository deviceGroupRepository;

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

    @Test
    @DisplayName("Rejects progress for non-target device or mismatched firmware image")
    void shouldRejectNonTargetAndMismatchedFirmware() {
        ChipType chipType = device.getChipType();
        Device outsider = deviceRepository.saveAndFlush(Device.builder()
                .name("Outsider")
                .chipType(chipType)
                .macAddress(randomMac())
                .apiKey("outsider-key-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());

        RecordUpdateProgressRequest nonTargetReq = RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentId)
                .firmwareImageId(firmware.getId())
                .status(UpdateHistoryStatus.STARTED)
                .build();

        assertThatThrownBy(() -> updateHistoryService.recordProgress(nonTargetReq, outsider))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("not a target");

        FirmwareImage otherFirmware = firmwareImageRepository.saveAndFlush(FirmwareImage.builder()
                .version("other-" + UUID.randomUUID().toString().substring(0, 8))
                .chipType(chipType)
                .fileName("other.bin")
                .filePath("/tmp/other.bin")
                .fileSize(1024L)
                .checksum("d".repeat(64))
                .signature("SIGNED")
                .isGeneric(false)
                .build());

        RecordUpdateProgressRequest mismatchReq = RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentId)
                .firmwareImageId(otherFirmware.getId())
                .status(UpdateHistoryStatus.STARTED)
                .build();

        assertThatThrownBy(() -> updateHistoryService.recordProgress(mismatchReq, device))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("does not match assignment");
    }

    @Test
    @DisplayName("Rejects open session switch across assignments unless STARTED with abandonPrevious=true")
    void shouldRejectCrossAssignmentMutationWithoutAbandonPrevious() {
        // Start assignment A
        updateHistoryService.recordProgress(RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentId)
                .firmwareImageId(firmware.getId())
                .status(UpdateHistoryStatus.STARTED)
                .build(), device);

        // Create a second assignment B (simulate another target on a separate group)
        DeviceGroup secondGroup = deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name("Switch-Group-" + UUID.randomUUID().toString().substring(0, 8))
                .description("test")
                .build());
        UpdateAssignment assignmentB = updateAssignmentRepository.saveAndFlush(UpdateAssignment.builder()
                .deviceGroup(secondGroup)
                .firmwareImage(firmware)
                .status(UpdateAssignmentStatus.PENDING)
                .build());
        targetRepository.saveAndFlush(UpdateAssignmentTarget.builder()
                .updateAssignment(assignmentB)
                .device(device)
                .chipTypeName(device.getChipType().getName())
                .build());

        // Attempting DOWNLOADING for B while A is open must fail
        RecordUpdateProgressRequest crossReq = RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentB.getId())
                .firmwareImageId(firmware.getId())
                .status(UpdateHistoryStatus.DOWNLOADING)
                .build();

        assertThatThrownBy(() -> updateHistoryService.recordProgress(crossReq, device))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("abandonPrevious=true");

        // Sending STARTED with abandonPrevious=true cleanly closes A and starts B
        updateHistoryService.recordProgress(RecordUpdateProgressRequest.builder()
                .assignmentId(assignmentB.getId())
                .firmwareImageId(firmware.getId())
                .status(UpdateHistoryStatus.STARTED)
                .abandonPrevious(true)
                .build(), device);

        assertThat(updateAssignmentRepository.findById(assignmentId).orElseThrow().getStatus())
                .isEqualTo(UpdateAssignmentStatus.FAILED);
        assertThat(updateAssignmentRepository.findById(assignmentB.getId()).orElseThrow().getStatus())
                .isEqualTo(UpdateAssignmentStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("check-for-update uses frozen targets and skips already-SUCCEEDED nodes on retry")
    void shouldRespectFrozenTargetsAndSkipSucceededOnRetry() {
        ChipType chipType = device.getChipType();
        DeviceGroup group = deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name("Frozen-Group-" + UUID.randomUUID().toString().substring(0, 8))
                .description("test")
                .build());

        Device member1 = deviceRepository.saveAndFlush(Device.builder()
                .name("Member-1")
                .chipType(chipType)
                .macAddress(randomMac())
                .apiKey("m1-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());
        member1.getDeviceGroups().add(group);
        deviceRepository.saveAndFlush(member1);

        Device member2 = deviceRepository.saveAndFlush(Device.builder()
                .name("Member-2")
                .chipType(chipType)
                .macAddress(randomMac())
                .apiKey("m2-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());
        member2.getDeviceGroups().add(group);
        deviceRepository.saveAndFlush(member2);

        UUID groupAssignmentId = updateAssignmentService.createAssignment(CreateUpdateAssignmentRequest.builder()
                .groupId(group.getId())
                .firmwareImageId(firmware.getId())
                .build()).id();

        // Late joiner added after snapshot must NOT see the update
        Device lateJoiner = deviceRepository.saveAndFlush(Device.builder()
                .name("Late-Joiner")
                .chipType(chipType)
                .macAddress(randomMac())
                .apiKey("late-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());
        lateJoiner.getDeviceGroups().add(group);
        deviceRepository.saveAndFlush(lateJoiner);

        assertThat(updateAssignmentService.checkForUpdate(lateJoiner).updateAvailable()).isFalse();

        // member1 succeeds; member2 fails -> PARTIALLY_COMPLETED
        for (UpdateHistoryStatus s : new UpdateHistoryStatus[]{
                UpdateHistoryStatus.STARTED, UpdateHistoryStatus.DOWNLOADING,
                UpdateHistoryStatus.DOWNLOADED, UpdateHistoryStatus.APPLYING, UpdateHistoryStatus.SUCCESS}) {
            updateHistoryService.recordProgress(RecordUpdateProgressRequest.builder()
                    .assignmentId(groupAssignmentId).firmwareImageId(firmware.getId()).status(s).build(), member1);
        }
        updateHistoryService.recordProgress(RecordUpdateProgressRequest.builder()
                .assignmentId(groupAssignmentId).firmwareImageId(firmware.getId()).status(UpdateHistoryStatus.STARTED).build(), member2);
        updateHistoryService.recordProgress(RecordUpdateProgressRequest.builder()
                .assignmentId(groupAssignmentId).firmwareImageId(firmware.getId()).status(UpdateHistoryStatus.FAILED).build(), member2);

        assertThat(updateAssignmentRepository.findById(groupAssignmentId).orElseThrow().getStatus())
                .isEqualTo(UpdateAssignmentStatus.PARTIALLY_COMPLETED);

        // Retry re-arms to PENDING: member2 sees the update, already-succeeded member1 does not
        updateHistoryService.retryFailed(groupAssignmentId);
        assertThat(updateAssignmentService.checkForUpdate(member1).updateAvailable()).isFalse();
        assertThat(updateAssignmentService.checkForUpdate(member2).updateAvailable()).isTrue();
    }
}
