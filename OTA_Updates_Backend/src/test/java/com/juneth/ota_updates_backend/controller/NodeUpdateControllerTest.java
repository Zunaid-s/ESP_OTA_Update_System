package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.mapper.UpdateAssignmentMapper;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentTargetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.mqtt.enabled=false")
class NodeUpdateControllerTest {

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
    private UpdateAssignmentRepository updateAssignmentRepository;

    @Autowired
    private UpdateAssignmentTargetRepository updateAssignmentTargetRepository;

    @Autowired
    private UpdateAssignmentMapper updateAssignmentMapper;

    private ChipType nodeMcuType;
    private ChipType esp32C3Type;
    private FirmwareImage nodeMcuFirmware;
    private Device nodeMcuDevice;
    private DeviceGroup mixedGroup;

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
                .apiKey("api-key-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .archived(archived)
                .build());
    }

    @BeforeEach
    void setup() {
        nodeMcuType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        esp32C3Type = chipTypeRepository.findByName("ESP32-C3").orElseThrow();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        nodeMcuFirmware = firmwareImageRepository.saveAndFlush(FirmwareImage.builder()
                .version("v2.1.0-" + suffix)
                .chipType(nodeMcuType)
                .fileName("nodemcu-" + suffix + ".bin")
                .filePath("/tmp/nodemcu-" + suffix + ".bin")
                .fileSize(4096L)
                .checksum("b".repeat(64))
                .signature("SIGNED_BY_CA")
                .isGeneric(false)
                .description("Stage 15 test firmware")
                .build());

        mixedGroup = deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name("Stage15-Group-" + suffix)
                .description("Test group")
                .build());

        nodeMcuDevice = createDevice("NodeMCU-" + suffix, nodeMcuType, false);
        nodeMcuDevice.getDeviceGroups().add(mixedGroup);
        nodeMcuDevice = deviceRepository.saveAndFlush(nodeMcuDevice);
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns 401 when API key is missing")
    void shouldReturn401WhenApiKeyMissing() throws Exception {
        mockMvc.perform(get("/api/nodes/check-for-update"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns 401 when API key is unrecognized")
    void shouldReturn401WhenApiKeyInvalid() throws Exception {
        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", "not-a-real-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns {\"updateAvailable\":false} when no pending update exists")
    void shouldReturnNoUpdateWhenNonePending() throws Exception {
        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", nodeMcuDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"updateAvailable\":false}", true));
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns direct pending assignment for device")
    void shouldReturnDirectPendingUpdate() throws Exception {
        UpdateAssignment assignment = updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(nodeMcuDevice, null, nodeMcuFirmware));

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", nodeMcuDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updateAvailable", is(true)))
                .andExpect(jsonPath("$.assignmentId", is(assignment.getId().toString())))
                .andExpect(jsonPath("$.firmwareImageId", is(nodeMcuFirmware.getId().toString())))
                .andExpect(jsonPath("$.version", is(nodeMcuFirmware.getVersion())))
                .andExpect(jsonPath("$.chipTypeName", is(nodeMcuType.getName())))
                .andExpect(jsonPath("$.fileSize", is(4096)))
                .andExpect(jsonPath("$.checksum", is("b".repeat(64))))
                .andExpect(jsonPath("$.signature", is("SIGNED_BY_CA")))
                .andExpect(jsonPath("$.description", is("Stage 15 test firmware")));
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns pending group assignment for compatible member")
    void shouldReturnGroupPendingUpdateForCompatibleMember() throws Exception {
        UpdateAssignment assignment = updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(null, mixedGroup, nodeMcuFirmware));

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", nodeMcuDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updateAvailable", is(true)))
                .andExpect(jsonPath("$.assignmentId", is(assignment.getId().toString())))
                .andExpect(jsonPath("$.firmwareImageId", is(nodeMcuFirmware.getId().toString())));
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update ignores group rollout for a different chip type")
    void shouldIgnoreIncompatibleChipTypeGroupUpdate() throws Exception {
        Device esp32C3Device = createDevice("C3-Member", esp32C3Type, false);
        esp32C3Device.getDeviceGroups().add(mixedGroup);
        esp32C3Device = deviceRepository.saveAndFlush(esp32C3Device);

        updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(null, mixedGroup, nodeMcuFirmware));

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", esp32C3Device.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"updateAvailable\":false}", true));
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update returns no update for archived device or archived firmware")
    void shouldIgnoreArchivedDeviceAndFirmware() throws Exception {
        Device archivedDevice = createDevice("Archived-Node", nodeMcuType, true);
        updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(archivedDevice, null, nodeMcuFirmware));

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", archivedDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"updateAvailable\":false}", true));

        nodeMcuFirmware.setArchived(true);
        firmwareImageRepository.saveAndFlush(nodeMcuFirmware);
        updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(nodeMcuDevice, null, nodeMcuFirmware));

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", nodeMcuDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"updateAvailable\":false}", true));
    }

    @Test
    @DisplayName("GET /api/nodes/check-for-update ignores non-PENDING assignments")
    void shouldIgnoreNonPendingAssignments() throws Exception {
        UpdateAssignment inProgress = updateAssignmentMapper.toEntity(nodeMcuDevice, null, nodeMcuFirmware);
        inProgress.setStatus(UpdateAssignmentStatus.IN_PROGRESS);
        updateAssignmentRepository.saveAndFlush(inProgress);

        mockMvc.perform(get("/api/nodes/check-for-update")
                        .header("X-Device-Api-Key", nodeMcuDevice.getApiKey()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"updateAvailable\":false}", true));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/update-assignments freezes compatible non-archived members into update_assignment_targets")
    void shouldFreezeCompatibleTargetsOnGroupAssignmentCreation() throws Exception {
        Device secondCompatible = createDevice("Second-NodeMCU", nodeMcuType, false);
        secondCompatible.getDeviceGroups().add(mixedGroup);
        deviceRepository.saveAndFlush(secondCompatible);

        Device incompatible = createDevice("C3-In-Group", esp32C3Type, false);
        incompatible.getDeviceGroups().add(mixedGroup);
        deviceRepository.saveAndFlush(incompatible);

        Device archivedCompatible = createDevice("Archived-NodeMCU", nodeMcuType, true);
        archivedCompatible.getDeviceGroups().add(mixedGroup);
        deviceRepository.saveAndFlush(archivedCompatible);

        String body = """
                {
                  "groupId": "%s",
                  "firmwareImageId": "%s",
                  "confirmUncoveredBoards": true
                }
                """.formatted(mixedGroup.getId(), nodeMcuFirmware.getId());

        String response = mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        tools.jackson.databind.JsonNode json = new tools.jackson.databind.ObjectMapper().readTree(response);
        UUID assignmentId = UUID.fromString(json.get("id").asText());

        var targets = updateAssignmentTargetRepository.findByUpdateAssignmentId(assignmentId);
        assertThat(targets).hasSize(2);
        assertThat(targets)
                .extracting(t -> t.getDevice().getId())
                .containsExactlyInAnyOrder(nodeMcuDevice.getId(), secondCompatible.getId());
        assertThat(targets)
                .allSatisfy(t -> assertThat(t.getChipTypeName()).isEqualTo(nodeMcuType.getName()));
    }
}
