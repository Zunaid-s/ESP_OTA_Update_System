package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.service.FirmwareStorageService;
import com.juneth.ota_updates_backend.service.UpdateAssignmentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.mqtt.enabled=false")
class FirmwareDownloadControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private DeviceGroupRepository deviceGroupRepository;

    @Autowired
    private FirmwareImageRepository firmwareImageRepository;

    @Autowired
    private FirmwareStorageService firmwareStorageService;

    @Autowired
    private UpdateAssignmentRepository updateAssignmentRepository;

    @Autowired
    private UpdateAssignmentService updateAssignmentService;

    private ChipType nodeMcuType;
    private ChipType esp32C3Type;
    private Device device;
    private FirmwareImage firmware;
    private byte[] binaryContent;
    private String storedFilePath;

    private String randomMac() {
        return String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256));
    }

    private Device createDevice(String name, ChipType type, boolean archived) {
        return deviceRepository.saveAndFlush(Device.builder()
                .name(name)
                .chipType(type)
                .macAddress(randomMac())
                .apiKey("dl-key-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .archived(archived)
                .build());
    }

    @BeforeEach
    void setup() {
        nodeMcuType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        esp32C3Type = chipTypeRepository.findByName("ESP32-C3").orElseThrow();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        binaryContent = ("ESP32-FIRMWARE-BINARY-" + suffix).getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile(
                "file", "stage17-" + suffix + ".bin", "application/octet-stream", binaryContent);

        storedFilePath = firmwareStorageService.store(file, "stage17-" + suffix + ".bin");
        String checksum = firmwareStorageService.calculateSha256(file);

        firmware = firmwareImageRepository.saveAndFlush(FirmwareImage.builder()
                .version("3.0.0-" + suffix)
                .chipType(nodeMcuType)
                .fileName("stage17-" + suffix + ".bin")
                .filePath(storedFilePath)
                .fileSize((long) binaryContent.length)
                .checksum(checksum)
                .signature("SIG_STAGE_17")
                .isGeneric(false)
                .build());

        device = createDevice("Download-Node-" + suffix, nodeMcuType, false);
    }

    @AfterEach
    void cleanup() throws Exception {
        if (storedFilePath != null) {
            Files.deleteIfExists(Path.of(storedFilePath));
        }
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download returns 401 when API key is missing or invalid")
    void shouldReturn401WhenUnauthorized() throws Exception {
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", "invalid-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download streams binary with headers and updates lastSeenAt")
    void shouldStreamFirmwareForAssignedDevice() throws Exception {
        updateAssignmentService.createAssignment(CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .firmwareImageId(firmware.getId())
                .build());
        assertThat(device.getLastSeenAt()).isNull();

        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(content().bytes(binaryContent))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, binaryContent.length))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(firmware.getFileName())))
                .andExpect(header().string("X-Firmware-Version", firmware.getVersion()))
                .andExpect(header().string("X-Firmware-Checksum", firmware.getChecksum()))
                .andExpect(header().string("X-Firmware-Signature", firmware.getSignature()));

        Device reloaded = deviceRepository.findById(device.getId()).orElseThrow();
        assertThat(reloaded.getLastSeenAt()).isNotNull();
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download allows IN_PROGRESS group target and blocks late joiner")
    void shouldAllowInProgressGroupTargetAndBlockLateJoiner() throws Exception {
        DeviceGroup group = deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name("DL-Group-" + UUID.randomUUID().toString().substring(0, 8))
                .description("test")
                .build());
        device.getDeviceGroups().add(group);
        device = deviceRepository.saveAndFlush(device);

        UUID assignmentId = updateAssignmentService.createAssignment(CreateUpdateAssignmentRequest.builder()
                .groupId(group.getId())
                .firmwareImageId(firmware.getId())
                .build()).id();

        UpdateAssignment assignment = updateAssignmentRepository.findById(assignmentId).orElseThrow();
        assignment.setStatus(UpdateAssignmentStatus.IN_PROGRESS);
        updateAssignmentRepository.saveAndFlush(assignment);

        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(binaryContent));

        Device lateJoiner = createDevice("Late-DL", nodeMcuType, false);
        lateJoiner.getDeviceGroups().add(group);
        lateJoiner = deviceRepository.saveAndFlush(lateJoiner);

        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", lateJoiner.getApiKey()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download returns 403 when device has no active assignment")
    void shouldReturn403WhenUnassigned() throws Exception {
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", org.hamcrest.Matchers.is(403)));
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download rejects archived device, archived firmware, and chip mismatch")
    void shouldRejectArchivedOrIncompatibleRequests() throws Exception {
        Device archivedDevice = createDevice("Archived-DL", nodeMcuType, true);
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", archivedDevice.getApiKey()))
                .andExpect(status().isBadRequest());

        Device wrongChip = createDevice("C3-DL", esp32C3Type, false);
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", wrongChip.getApiKey()))
                .andExpect(status().isBadRequest());

        firmware.setArchived(true);
        firmwareImageRepository.saveAndFlush(firmware);
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /api/nodes/firmware/{id}/download returns 404 when firmware record or file is missing")
    void shouldReturn404WhenFirmwareOrFileMissing() throws Exception {
        mockMvc.perform(get("/api/nodes/firmware/{id}/download", UUID.randomUUID())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isNotFound());

        updateAssignmentService.createAssignment(CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .firmwareImageId(firmware.getId())
                .build());
        Files.deleteIfExists(Path.of(storedFilePath));

        mockMvc.perform(get("/api/nodes/firmware/{id}/download", firmware.getId())
                        .header("X-Device-Api-Key", device.getApiKey()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("FirmwareStorageService rejects path traversal outside storage directory")
    void shouldRejectPathTraversalOnLoad() {
        assertThatThrownBy(() -> firmwareStorageService.loadAsResource("../../etc/passwd"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("outside storage directory");
    }
}
