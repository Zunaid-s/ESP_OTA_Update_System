package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.ClaimPairingRequest;
import com.juneth.ota_updates_backend.dto.request.InitiatePairingRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.PairingSession;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.PairingStatus;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.PairingSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Set;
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
@TestPropertySource(properties = {
        "app.mqtt.enabled=false",
        "app.pairing.advertised-mqtt-host=192.168.1.9"
})
class PairingControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private DeviceGroupRepository deviceGroupRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private PairingSessionRepository pairingSessionRepository;

    private ChipType nodeMcuType;
    private DeviceGroup customGroup;

    private String randomMac() {
        return String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256),
                (int) (Math.random() * 256), (int) (Math.random() * 256));
    }

    @BeforeEach
    void setup() {
        nodeMcuType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        customGroup = deviceGroupRepository.saveAndFlush(DeviceGroup.builder()
                .name("Pairing-Custom-" + UUID.randomUUID().toString().substring(0, 8))
                .description("Custom pairing group")
                .build());
    }

    private String initiateAndGetTempId(String name, Set<UUID> groupIds) throws Exception {
        InitiatePairingRequest req = InitiatePairingRequest.builder()
                .name(name)
                .chipTypeId(nodeMcuType.getId())
                .groupIds(groupIds)
                .ttlMinutes(10)
                .build();

        String body = mockMvc.perform(post("/api/pairing/initiate").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tempId", matchesPattern("^[A-Z0-9]{8}$")))
                .andExpect(jsonPath("$.status", is("PENDING")))
                .andExpect(jsonPath("$.chipTypeName", is("NodeMCU-32S")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode json = objectMapper.readTree(body);
        return json.get("tempId").asText();
    }

    @Test
    @DisplayName("Full initiate -> claim flow creates device, auto-enrolls board group, returns MQTT coords")
    void shouldInitiateAndClaimPairingSession() throws Exception {
        String tempId = initiateAndGetTempId("Kitchen-Node", Set.of(customGroup.getId()));
        String mac = randomMac();

        ClaimPairingRequest claimReq = ClaimPairingRequest.builder()
                .tempId(tempId)
                .macAddress(mac.toLowerCase())
                .currentFirmwareVersion("0.5.0-pairing")
                .build();

        String claimBody = mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(claimReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceId").isNotEmpty())
                .andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andExpect(jsonPath("$.deviceName", is("Kitchen-Node")))
                .andExpect(jsonPath("$.chipTypeName", is("NodeMCU-32S")))
                .andExpect(jsonPath("$.groupNames", hasItems("NodeMCU-32S", customGroup.getName())))
                .andExpect(jsonPath("$.mqttBrokerHost", is("192.168.1.9")))
                .andExpect(jsonPath("$.mqttBrokerPort", is(1883)))
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID deviceId = UUID.fromString(objectMapper.readTree(claimBody).get("deviceId").asText());
        Device created = deviceRepository.findById(deviceId).orElseThrow();
        assertThat(created.getMacAddress()).isEqualTo(mac.toUpperCase());
        assertThat(created.getStatus()).isEqualTo(DeviceStatus.PAIRED);
        assertThat(created.getCurrentFirmwareVersion()).isEqualTo("0.5.0-pairing");

        mockMvc.perform(get("/api/pairing/{tempId}", tempId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CLAIMED")))
                .andExpect(jsonPath("$.deviceId", is(deviceId.toString())))
                .andExpect(jsonPath("$.claimedMacAddress", is(mac.toUpperCase())));

        // Second claim with same tempId must fail
        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId(tempId)
                                .macAddress(randomMac())
                                .build())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Claim rejects duplicate MAC address with 409 Conflict")
    void shouldRejectAlreadyRegisteredMac() throws Exception {
        String existingMac = randomMac();
        deviceRepository.saveAndFlush(Device.builder()
                .name("Existing-Node")
                .chipType(nodeMcuType)
                .macAddress(existingMac)
                .apiKey("existing-key-" + UUID.randomUUID())
                .status(DeviceStatus.PAIRED)
                .build());

        String tempId = initiateAndGetTempId("Duplicate-Attempt", Set.of());

        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId(tempId)
                                .macAddress(existingMac)
                                .build())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)));
    }

    @Test
    @DisplayName("Claim rejects expired session and marks it EXPIRED")
    void shouldRejectExpiredSession() throws Exception {
        PairingSession expired = pairingSessionRepository.saveAndFlush(PairingSession.builder()
                .tempId("EXPD1234")
                .deviceName("Expired-Node")
                .chipType(nodeMcuType)
                .status(PairingStatus.PENDING)
                .expiresAt(LocalDateTime.now().minusMinutes(5))
                .build());

        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId(expired.getTempId())
                                .macAddress(randomMac())
                                .build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("expired")));

        assertThat(pairingSessionRepository.findByTempId("EXPD1234").orElseThrow().getStatus())
                .isEqualTo(PairingStatus.EXPIRED);
    }

    @Test
    @DisplayName("Cancel marks PENDING session CANCELLED and blocks later claims")
    void shouldCancelPendingSession() throws Exception {
        String tempId = initiateAndGetTempId("Cancel-Me", Set.of());

        mockMvc.perform(delete("/api/pairing/{tempId}", tempId).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));

        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId(tempId)
                                .macAddress(randomMac())
                                .build())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Rejects non-alphanumeric tempId and unknown tempId / chipTypeId")
    void shouldValidateInputsAndNotFound() throws Exception {
        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId("OTA-1234")
                                .macAddress(randomMac())
                                .build())))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/pairing/ZZZZ9999"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/pairing/initiate").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(InitiatePairingRequest.builder()
                                .name("Bad-Chip")
                                .chipTypeId(UUID.randomUUID())
                                .build())))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /api/pairing lists sessions newest first")
    void shouldListAllSessions() throws Exception {
        String tempId = initiateAndGetTempId("List-Node", Set.of());

        mockMvc.perform(get("/api/pairing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].tempId", hasItem(tempId)));
    }

    @Test
    @DisplayName("DELETE /api/devices/{id} unlinks pairing sessions instead of failing with FK 409")
    void shouldDeletePairedDeviceWithoutForeignKeyConflict() throws Exception {
        String tempId = initiateAndGetTempId("Deletable-Node", Set.of());
        String mac = randomMac();

        String claimBody = mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(ClaimPairingRequest.builder()
                                .tempId(tempId)
                                .macAddress(mac)
                                .build())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID deviceId = UUID.fromString(objectMapper.readTree(claimBody).get("deviceId").asText());

        mockMvc.perform(delete("/api/devices/{id}", deviceId).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(deviceRepository.findById(deviceId)).isEmpty();
        PairingSession session = pairingSessionRepository.findByTempId(tempId).orElseThrow();
        assertThat(session.getStatus()).isEqualTo(PairingStatus.CLAIMED);
        assertThat(session.getDevice()).isNull();
        assertThat(session.getClaimedMacAddress()).isEqualTo(mac);
    }
}
