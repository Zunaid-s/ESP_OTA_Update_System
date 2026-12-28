package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.dto.response.AssignmentConflictResponse;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(roles = "ADMIN")
class UpdateAssignmentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UpdateAssignmentRepository updateAssignmentRepository;

    @Autowired
    private FirmwareImageRepository firmwareImageRepository;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private DeviceGroupRepository deviceGroupRepository;

    @Autowired
    private UpdateAssignmentMapper updateAssignmentMapper;

    private ChipType chipType;
    private FirmwareImage firmwareImage;
    private Device device;
    private DeviceGroup deviceGroup;

    private String randomMac() {
        return String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256));
    }

    private Device createDevice(String name, ChipType type) {
        return deviceRepository.saveAndFlush(Device.builder()
                .name(name)
                .chipType(type)
                .macAddress(randomMac())
                .apiKey("test-api-key-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());
    }

    private DeviceGroup createGroup(String namePrefix) {
        String uniqueName = namePrefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        return deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name(uniqueName)
                .description("Test device group " + uniqueName)
                .build());
    }

    /**
     * Device owns the many-to-many, so membership must be added on the device side —
     * adding to {@code DeviceGroup.devices} alone is not persisted.
     */
    private void addToGroup(Device member, DeviceGroup group) {
        member.getDeviceGroups().add(group);
        deviceRepository.saveAndFlush(member);
    }

    @BeforeEach
    void setup() {
        chipType = chipTypeRepository.findByName("NodeMCU-32S")
                .orElseGet(() -> chipTypeRepository.saveAndFlush(ChipType.builder()
                        .name("NodeMCU-32S")
                        .description("NodeMCU ESP32-S 38-pin development board")
                        .flashSize(4 * 1024 * 1024)
                        .build()));

        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        firmwareImage = firmwareImageRepository.saveAndFlush(FirmwareImage.builder()
                .version("v1.0.0-" + uniqueSuffix)
                .chipType(chipType)
                .fileName("test-firmware-" + uniqueSuffix + ".bin")
                .filePath("/tmp/test-firmware-" + uniqueSuffix + ".bin")
                .fileSize(1024L)
                .checksum("a".repeat(64))
                .signature("VALID_SIGNATURE")
                .isGeneric(false)
                .description("Test firmware")
                .build());

        device = createDevice("Test Device-" + uniqueSuffix, chipType);
        deviceGroup = createGroup("Test Group");

        // Stage 12 checks that a group actually contains devices running the board the
        // firmware was built for, so the shared group needs a member.
        addToGroup(device, deviceGroup);
    }

    @Test
    @DisplayName("Should create update assignment for device")
    void shouldCreateAssignmentForDevice() throws Exception {
        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status", is("PENDING")))
                .andExpect(jsonPath("$.firmwareImageId", is(firmwareImage.getId().toString())))
                .andExpect(jsonPath("$.deviceId", is(device.getId().toString())))
                .andExpect(jsonPath("$.groupId", is(nullValue())))
                .andExpect(jsonPath("$.firmwareVersion", is(firmwareImage.getVersion())))
                .andExpect(jsonPath("$.chipTypeName", is(chipType.getName())));
    }

    @Test
    @DisplayName("Should reject assignment when device has active PENDING assignment")
    void shouldRejectAssignmentWhenDeviceHasActive() throws Exception {
        UpdateAssignment existing = updateAssignmentMapper.toEntity(device, null, firmwareImage);
        existing.setStatus(UpdateAssignmentStatus.PENDING);
        updateAssignmentRepository.saveAndFlush(existing);

        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.error", is("Conflict")))
                .andExpect(jsonPath("$.message", containsString("already has an active update assignment")))
                .andExpect(jsonPath("$.overridePossible", is(true)))
                .andExpect(jsonPath("$.requiredConfirmations", hasItem(AssignmentConflictResponse.CONFIRM_OVERRIDE)));
    }

    @Test
    @DisplayName("Should reject assignment when group has active IN_PROGRESS assignment")
    void shouldRejectAssignmentWhenGroupHasActive() throws Exception {
        UpdateAssignment existing = updateAssignmentMapper.toEntity(null, deviceGroup, firmwareImage);
        existing.setStatus(UpdateAssignmentStatus.IN_PROGRESS);
        updateAssignmentRepository.saveAndFlush(existing);

        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .groupId(deviceGroup.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.error", is("Conflict")))
                .andExpect(jsonPath("$.message", containsString("already in progress")))
                .andExpect(jsonPath("$.overridePossible", is(false)))
                .andExpect(jsonPath("$.requiredConfirmations", hasSize(0)))
                .andExpect(jsonPath("$.busyAssignments", hasSize(0)));
    }

    @Test
    @DisplayName("Should reject assignment when device chip type does not match firmware chip type")
    void shouldRejectWhenChipTypeMismatch() throws Exception {
        ChipType otherChipType = chipTypeRepository.findByName("ESP32-C3")
                .orElseGet(() -> chipTypeRepository.saveAndFlush(ChipType.builder()
                        .name("ESP32-C3")
                        .description("ESP32-C3 board")
                        .flashSize(4 * 1024 * 1024)
                        .build()));
        Device incompatibleDevice = createDevice("Incompatible Device", otherChipType);

        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .deviceId(incompatibleDevice.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString("chip type does not match")));
    }

    @Test
    @DisplayName("Should reject when both deviceId and groupId specified")
    void shouldRejectWhenBothTargetSpecified() throws Exception {
        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .deviceId(device.getId())
                .groupId(deviceGroup.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.validationErrors.validTarget",
                        containsString("Either deviceId or groupId must be provided, but not both")));
    }

    @Test
    @DisplayName("Should reject when neither deviceId nor groupId specified")
    void shouldRejectWhenNoTargetSpecified() throws Exception {
        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.validationErrors.validTarget",
                        containsString("Either deviceId or groupId must be provided, but not both")));
    }

    @Test
    @DisplayName("Should create assignment for group")
    void shouldCreateAssignmentForGroup() throws Exception {
        CreateUpdateAssignmentRequest request = CreateUpdateAssignmentRequest.builder()
                .groupId(deviceGroup.getId())
                .firmwareImageId(firmwareImage.getId())
                .build();

        mockMvc.perform(post("/api/update-assignments").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status", is("PENDING")))
                .andExpect(jsonPath("$.firmwareImageId", is(firmwareImage.getId().toString())))
                .andExpect(jsonPath("$.deviceId", is(nullValue())))
                .andExpect(jsonPath("$.groupId", is(deviceGroup.getId().toString())));
    }

    @Test
    @DisplayName("Should get assignment by ID")
    void shouldGetAssignmentById() throws Exception {
        UpdateAssignment saved = updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(device, null, firmwareImage));

        mockMvc.perform(get("/api/update-assignments/{id}", saved.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(saved.getId().toString())))
                .andExpect(jsonPath("$.deviceId", is(device.getId().toString())))
                .andExpect(jsonPath("$.firmwareImageId", is(firmwareImage.getId().toString())))
                .andExpect(jsonPath("$.status", is("PENDING")));
    }

    @Test
    @DisplayName("Should return 404 when assignment not found")
    void shouldReturn404WhenNotFound() throws Exception {
        UUID nonExistentId = UUID.randomUUID();

        mockMvc.perform(get("/api/update-assignments/{id}", nonExistentId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentId.toString())));
    }

    @Test
    @DisplayName("Should list all assignments")
    void shouldListAllAssignments() throws Exception {
        for (int i = 0; i < 3; i++) {
            Device target = createDevice("List Test Device-" + i, chipType);
            CreateUpdateAssignmentRequest req = CreateUpdateAssignmentRequest.builder()
                    .deviceId(target.getId())
                    .firmwareImageId(firmwareImage.getId())
                    .build();
            mockMvc.perform(post("/api/update-assignments").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/update-assignments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(3))));
    }

    @Test
    @DisplayName("Should list assignments by group and by device, and cancel PENDING assignments")
    void shouldGetByGroupByDeviceAndCancelPending() throws Exception {
        UpdateAssignment groupAssignment = updateAssignmentRepository.saveAndFlush(
                updateAssignmentMapper.toEntity(null, deviceGroup, firmwareImage));

        mockMvc.perform(get("/api/update-assignments/by-group/{groupId}", deviceGroup.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(groupAssignment.getId().toString())));

        mockMvc.perform(get("/api/update-assignments/by-device/{deviceId}", device.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(groupAssignment.getId().toString())));

        mockMvc.perform(delete("/api/update-assignments/{id}", groupAssignment.getId()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));

        UpdateAssignment inProgress = updateAssignmentMapper.toEntity(device, null, firmwareImage);
        inProgress.setStatus(UpdateAssignmentStatus.IN_PROGRESS);
        inProgress = updateAssignmentRepository.saveAndFlush(inProgress);

        mockMvc.perform(delete("/api/update-assignments/{id}", inProgress.getId()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Only PENDING")));
    }
}
