package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.CreateDeviceRequest;
import com.juneth.ota_updates_backend.dto.request.UpdateDeviceRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.entity.UpdateAssignmentTarget;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentTargetRepository;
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

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(roles = "ADMIN")
class DeviceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceGroupRepository deviceGroupRepository;

    @Autowired
    private FirmwareImageRepository firmwareImageRepository;

    @Autowired
    private UpdateAssignmentRepository updateAssignmentRepository;

    @Autowired
    private UpdateAssignmentTargetRepository updateAssignmentTargetRepository;

    private String randomMac() {
        return String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                (int)(Math.random() * 256), (int)(Math.random() * 256),
                (int)(Math.random() * 256), (int)(Math.random() * 256),
                (int)(Math.random() * 256), (int)(Math.random() * 256));
    }

    @Test
    @DisplayName("POST /api/devices should create a new device")
    void shouldCreateNewDevice() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String uniqueMac = randomMac();

        CreateDeviceRequest request = CreateDeviceRequest.builder()
                .name("Living Room Sensor")
                .macAddress(uniqueMac)
                .chipTypeId(chipType.getId())
                .build();

        mockMvc.perform(post("/api/devices").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name", is("Living Room Sensor")))
                .andExpect(jsonPath("$.macAddress").value(uniqueMac.toUpperCase()))
                .andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andExpect(jsonPath("$.chipTypeName", is("NodeMCU-32S")));

        Optional<Device> created = deviceRepository.findByMacAddress(uniqueMac.toUpperCase());
        assertThat(created).isPresent();
        assertThat(created.get().getApiKey()).isNotBlank();
    }

    @Test
    @DisplayName("POST /api/devices should return 409 Conflict when MAC address already exists")
    void shouldReturn409WhenDuplicateMacAddress() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3").orElseThrow();
        String duplicateMac = randomMac();

        deviceRepository.saveAndFlush(Device.builder()
                .name("Existing Device")
                .macAddress(duplicateMac.toUpperCase())
                .apiKey("existing-api-key-" + UUID.randomUUID())
                .chipType(chipType)
                .build());

        CreateDeviceRequest duplicateRequest = CreateDeviceRequest.builder()
                .name("Duplicate Device")
                .macAddress(duplicateMac)
                .chipTypeId(chipType.getId())
                .build();

        mockMvc.perform(post("/api/devices").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(duplicateRequest)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.error", is("Conflict")));
    }

    @Test
    @DisplayName("POST /api/devices should return 404 when chip type does not exist")
    void shouldReturn404WhenChipTypeNotFound() throws Exception {
        UUID nonExistentChipTypeId = UUID.randomUUID();
        String uniqueMac = randomMac();

        CreateDeviceRequest request = CreateDeviceRequest.builder()
                .name("Device with Invalid ChipType")
                .macAddress(uniqueMac)
                .chipTypeId(nonExistentChipTypeId)
                .build();

        mockMvc.perform(post("/api/devices").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentChipTypeId.toString())));
    }

    @Test
    @DisplayName("GET /api/devices should return list of all devices")
    void shouldGetAllDevices() throws Exception {
        mockMvc.perform(get("/api/devices")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)));
    }

    @Test
    @DisplayName("GET /api/devices/{id} should return device when found")
    void shouldGetDeviceById() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-S3-SuperMini").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device saved = deviceRepository.save(Device.builder()
                .name("Test Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(get("/api/devices/{id}", saved.getId())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(saved.getId().toString())))
                .andExpect(jsonPath("$.name", is("Test Device")))
                .andExpect(jsonPath("$.macAddress", is(mac.toUpperCase())));
    }

    @Test
    @DisplayName("GET /api/devices/{id} should return 404 when not found")
    void shouldReturn404WhenDeviceNotFound() throws Exception {
        UUID nonExistentId = UUID.randomUUID();

        mockMvc.perform(get("/api/devices/{id}", nonExistentId)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentId.toString())));
    }

    @Test
    @DisplayName("GET /api/devices/by-mac/{macAddress} should return device by MAC address")
    void shouldGetDeviceByMacAddress() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3-SuperMini").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        deviceRepository.saveAndFlush(Device.builder()
                .name("MAC Lookup Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(get("/api/devices/by-mac/{macAddress}", mac)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.macAddress", is(mac.toUpperCase())))
                .andExpect(jsonPath("$.name", is("MAC Lookup Device")));
    }

    @Test
    @DisplayName("GET /api/devices/by-api-key/{apiKey} should return device by API key")
    void shouldGetDeviceByApiKey() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String mac = randomMac();
        String apiKey = "unique-api-key-" + UUID.randomUUID().toString();

        deviceRepository.saveAndFlush(Device.builder()
                .name("API Key Lookup Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(get("/api/devices/by-api-key/{apiKey}", apiKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKey", is(apiKey)))
                .andExpect(jsonPath("$.name", is("API Key Lookup Device")));
    }

    @Test
    @DisplayName("PUT /api/devices/{id} should update device details")
    void shouldUpdateDevice() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device created = deviceRepository.save(Device.builder()
                .name("Original Name")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        UpdateDeviceRequest updateRequest = UpdateDeviceRequest.builder()
                .name("Updated Name")
                .build();

        mockMvc.perform(put("/api/devices/{id}", created.getId()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(created.getId().toString())))
                .andExpect(jsonPath("$.name", is("Updated Name")));

        Device reloaded = deviceRepository.findById(created.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("Updated Name");
    }

    @Test
    @DisplayName("POST /api/devices/{deviceId}/groups/{groupId} should add device to group")
    void shouldAddDeviceToGroup() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        DeviceGroup group = deviceGroupRepository.findByName("NodeMCU-32S").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device device = deviceRepository.save(Device.builder()
                .name("Group Test Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(post("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(device.getId().toString())))
                .andExpect(jsonPath("$.groups", hasSize(1)))
                .andExpect(jsonPath("$.groups[0].name", is("NodeMCU-32S")));

        Device reloaded = deviceRepository.findById(device.getId()).orElseThrow();
        assertThat(reloaded.getDeviceGroups()).hasSize(1);
        assertThat(reloaded.getDeviceGroups().iterator().next().getName()).isEqualTo("NodeMCU-32S");
    }

    @Test
    @DisplayName("POST /api/devices/{deviceId}/groups/{groupId} should return 400 when already member")
    void shouldReturn400WhenAlreadyGroupMember() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-s3").orElseThrow();
        DeviceGroup group = deviceGroupRepository.findByName("ESP32-s3").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device device = deviceRepository.save(Device.builder()
                .name("Already Member Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        // Add to group first time
        mockMvc.perform(post("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isOk());

        // Try adding again
        mockMvc.perform(post("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString("already a member")));
    }

    @Test
    @DisplayName("DELETE /api/devices/{deviceId}/groups/{groupId} should remove device from group")
    void shouldRemoveDeviceFromGroup() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3").orElseThrow();
        DeviceGroup group = deviceGroupRepository.findByName("ESP32-C3").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device device = deviceRepository.save(Device.builder()
                .name("Remove From Group Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        // Add to group first
        mockMvc.perform(post("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isOk());

        // Remove from group
        mockMvc.perform(delete("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups", hasSize(0)));

        Device reloaded = deviceRepository.findById(device.getId()).orElseThrow();
        assertThat(reloaded.getDeviceGroups()).isEmpty();
    }

    @Test
    @DisplayName("DELETE /api/devices/{deviceId}/groups/{groupId} should return 400 when not member")
    void shouldReturn400WhenNotGroupMember() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-S3-SuperMini").orElseThrow();
        DeviceGroup group = deviceGroupRepository.findByName("ESP32-S3-SuperMini").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device device = deviceRepository.save(Device.builder()
                .name("Not Member Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(delete("/api/devices/{deviceId}/groups/{groupId}", device.getId(), group.getId()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString("not a member")));
    }

    @Test
    @DisplayName("DELETE /api/devices/{id} should delete device")
    void shouldDeleteDevice() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String mac = randomMac();
        String apiKey = "api-key-" + UUID.randomUUID().toString();

        Device created = deviceRepository.save(Device.builder()
                .name("To Delete Device")
                .macAddress(mac.toUpperCase())
                .apiKey(apiKey)
                .chipType(chipType)
                .build());

        mockMvc.perform(delete("/api/devices/{id}", created.getId()).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(deviceRepository.findById(created.getId())).isEmpty();
    }

    @Test
    @DisplayName("DELETE /api/devices/{id} should remove CANCELLED direct assignment and target snapshot when no history exists")
    void shouldDeleteDeviceWithCancelledAssignmentAndTarget() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        Device created = deviceRepository.save(Device.builder()
                .name("Cancelled Assignment Device")
                .macAddress(randomMac().toUpperCase())
                .apiKey("api-key-" + UUID.randomUUID())
                .chipType(chipType)
                .build());
        FirmwareImage fw = firmwareImageRepository.save(FirmwareImage.builder()
                .version("test-cancel-" + UUID.randomUUID().toString().substring(0, 8))
                .chipType(chipType)
                .fileName("test.bin")
                .filePath("/tmp/test.bin")
                .fileSize(100L)
                .checksum("0".repeat(64))
                .signature("sig")
                .isGeneric(false)
                .build());
        UpdateAssignment assignment = updateAssignmentRepository.save(UpdateAssignment.builder()
                .device(created)
                .firmwareImage(fw)
                .status(UpdateAssignmentStatus.CANCELLED)
                .build());
        updateAssignmentTargetRepository.saveAndFlush(UpdateAssignmentTarget.builder()
                .updateAssignment(assignment)
                .device(created)
                .chipTypeName(chipType.getName())
                .build());

        mockMvc.perform(delete("/api/devices/{id}", created.getId()).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(deviceRepository.findById(created.getId())).isEmpty();
        assertThat(updateAssignmentRepository.findById(assignment.getId())).isEmpty();
        assertThat(updateAssignmentTargetRepository.findByUpdateAssignmentId(assignment.getId())).isEmpty();
    }
}
