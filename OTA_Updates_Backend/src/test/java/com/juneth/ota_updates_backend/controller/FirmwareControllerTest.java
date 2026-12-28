package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.UpdateFirmwareRequest;
import com.juneth.ota_updates_backend.dto.request.UploadFirmwareMetadataRequest;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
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
class FirmwareControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ChipTypeRepository chipTypeRepository;

    @Autowired
    private FirmwareImageRepository firmwareImageRepository;

    private static final byte[] DUMMY_FIRMWARE_BYTES = "ESP32_FIRMWARE_BINARY_DATA_V1".getBytes();

    @Test
    @DisplayName("POST /api/firmware/upload should successfully upload signed firmware binary with form parameters")
    void shouldUploadSignedFirmwareWithFormParams() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String version = "v1.0.0-" + UUID.randomUUID().toString().substring(0, 8);
        String signature = "MEQCIB8Z3s6mK1x2...VALID_ECDSA_SIGNATURE";

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "firmware.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", signature)
                        .param("isGeneric", "false")
                        .param("description", "Initial release for NodeMCU-32S"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.version", is(version)))
                .andExpect(jsonPath("$.chipTypeId", is(chipType.getId().toString())))
                .andExpect(jsonPath("$.chipTypeName", is("NodeMCU-32S")))
                .andExpect(jsonPath("$.fileName", is("firmware.bin")))
                .andExpect(jsonPath("$.fileSize", is(DUMMY_FIRMWARE_BYTES.length)))
                .andExpect(jsonPath("$.checksum", matchesPattern("^[a-f0-9]{64}$")))
                .andExpect(jsonPath("$.signature", is(signature)))
                .andExpect(jsonPath("$.isGeneric", is(false)))
                .andExpect(jsonPath("$.description", is("Initial release for NodeMCU-32S")));

        Optional<FirmwareImage> saved = firmwareImageRepository.findByChipTypeIdAndVersion(chipType.getId(), version);
        assertThat(saved).isPresent();
        assertThat(saved.get().getFilePath()).isNotEmpty();
        assertThat(Files.exists(Path.of(saved.get().getFilePath()))).isTrue();
    }

    @Test
    @DisplayName("POST /api/firmware/upload should successfully upload signed firmware using JSON metadata part")
    void shouldUploadSignedFirmwareWithJsonMetadataPart() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-s3").orElseThrow();
        String version = "v2.1.0-" + UUID.randomUUID().toString().substring(0, 8);
        String signature = "SIG_SECURE_ECDSA_SHA256_ESP32_S3";

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "app-update.bin",
                "application/octet-stream",
                "ANOTHER_FIRMWARE_PAYLOAD_FOR_ESP32_S3".getBytes()
        );

        UploadFirmwareMetadataRequest metadata = UploadFirmwareMetadataRequest.builder()
                .version(version)
                .chipTypeId(chipType.getId())
                .signature(signature)
                .isGeneric(true)
                .description("Production S3 firmware")
                .build();

        MockMultipartFile metadataPart = new MockMultipartFile(
                "metadata",
                "",
                MediaType.APPLICATION_JSON_VALUE,
                objectMapper.writeValueAsBytes(metadata)
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .file(metadataPart))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.version", is(version)))
                .andExpect(jsonPath("$.chipTypeName", is("ESP32-s3")))
                .andExpect(jsonPath("$.fileName", is("app-update.bin")))
                .andExpect(jsonPath("$.checksum", matchesPattern("^[a-f0-9]{64}$")))
                .andExpect(jsonPath("$.signature", is(signature)))
                .andExpect(jsonPath("$.isGeneric", is(true)));
    }

    @Test
    @DisplayName("POST /api/firmware/upload should reject unsigned firmware")
    void shouldRejectUnsignedFirmware() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3").orElseThrow();

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "unsigned-firmware.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", "v1.0.0")
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "")) // Empty signature
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString("signature is mandatory")));
    }

    @Test
    @DisplayName("POST /api/firmware/upload should reject non-bin file extension")
    void shouldRejectNonBinFile() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();

        MockMultipartFile txtFile = new MockMultipartFile(
                "file",
                "firmware.txt",
                "text/plain",
                "THIS_IS_NOT_A_BIN_FILE".getBytes()
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(txtFile)
                        .param("version", "v1.0.0")
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "VALID_SIGNATURE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString(".bin firmware binary files are supported")));
    }

    @Test
    @DisplayName("POST /api/firmware/upload should reject empty file")
    void shouldRejectEmptyFile() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();

        MockMultipartFile emptyFile = new MockMultipartFile(
                "file",
                "empty.bin",
                "application/octet-stream",
                new byte[0]
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(emptyFile)
                        .param("version", "v1.0.0")
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "VALID_SIGNATURE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.message", containsString("cannot be empty")));
    }

    @Test
    @DisplayName("POST /api/firmware/upload should reject duplicate version for the same chip type")
    void shouldRejectDuplicateVersionForSameChipType() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-S3-SuperMini").orElseThrow();
        String version = "v3.0.0-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile1 = new MockMultipartFile(
                "file",
                "firmware-1.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        // Upload first time
        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile1)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "VALID_SIG_1"))
                .andExpect(status().isCreated());

        MockMultipartFile binFile2 = new MockMultipartFile(
                "file",
                "firmware-2.bin",
                "application/octet-stream",
                "ANOTHER_BINARY_CONTENT".getBytes()
        );

        // Upload second time with same version & chip type
        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile2)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "VALID_SIG_2"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.message", containsString(version)));
    }

    @Test
    @DisplayName("POST /api/firmware/upload should allow same version for different chip types")
    void shouldAllowSameVersionForDifferentChipTypes() throws Exception {
        ChipType nodeMcu = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        ChipType esp32C3 = chipTypeRepository.findByName("ESP32-C3").orElseThrow();
        String sharedVersion = "v5.0.0-shared-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "shared.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        // Upload for NodeMCU-32S
        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", sharedVersion)
                        .param("chipTypeId", nodeMcu.getId().toString())
                        .param("signature", "SIG_NODEMCU"))
                .andExpect(status().isCreated());

        // Upload for ESP32-C3 with the same version
        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", sharedVersion)
                        .param("chipTypeId", esp32C3.getId().toString())
                        .param("signature", "SIG_ESP32C3"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("POST /api/firmware/upload should return 404 when chip type does not exist")
    void shouldReturn404WhenChipTypeNotFound() throws Exception {
        UUID nonExistentChipTypeId = UUID.randomUUID();

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "firmware.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", "v1.0.0")
                        .param("chipTypeId", nonExistentChipTypeId.toString())
                        .param("signature", "VALID_SIG"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentChipTypeId.toString())));
    }

    @Test
    @DisplayName("GET /api/firmware/{id} should return firmware metadata when found")
    void shouldGetFirmwareById() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String version = "v1.2.3-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "lookup-test.bin",
                "application/octet-stream",
                "LOOKUP_TEST_BYTES".getBytes()
        );

        String responseStr = mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_LOOKUP"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String id = objectMapper.readTree(responseStr).get("id").asString();

        mockMvc.perform(get("/api/firmware/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(id)))
                .andExpect(jsonPath("$.version", is(version)))
                .andExpect(jsonPath("$.chipTypeName", is("NodeMCU-32S")))
                .andExpect(jsonPath("$.fileName", is("lookup-test.bin")));
    }

    @Test
    @DisplayName("GET /api/firmware/{id} should return 404 when not found")
    void shouldReturn404WhenFirmwareNotFound() throws Exception {
        UUID nonExistentId = UUID.randomUUID();

        mockMvc.perform(get("/api/firmware/{id}", nonExistentId)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentId.toString())));
    }

    @Test
    @DisplayName("GET /api/firmware should return list of all uploaded firmware images")
    void shouldGetAllFirmware() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-s3").orElseThrow();
        String version = "v4.0.0-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "list-test.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_LIST_TEST"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/firmware")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)))
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));
    }

    @Test
    @DisplayName("GET /api/firmware/by-chip-type/{chipTypeId} should return firmware filtered by chip type")
    void shouldGetFirmwareByChipTypeId() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-C3").orElseThrow();
        String version = "v4.1.0-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "c3-filter-test.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_C3_FILTER"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/firmware/by-chip-type/{chipTypeId}", chipType.getId())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))))
                .andExpect(jsonPath("$[*].chipTypeName", everyItem(is("ESP32-C3"))));
    }

    @Test
    @DisplayName("GET /api/firmware/by-chip-type/{chipTypeId} should return 404 for non-existent chip type")
    void shouldReturn404WhenGetFirmwareByNonExistentChipType() throws Exception {
        UUID nonExistentChipTypeId = UUID.randomUUID();

        mockMvc.perform(get("/api/firmware/by-chip-type/{chipTypeId}", nonExistentChipTypeId)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentChipTypeId.toString())));
    }

    @Test
    @DisplayName("GET /api/firmware/by-version/{version} should return firmware with matching version")
    void shouldGetFirmwareByVersion() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("ESP32-S3-SuperMini").orElseThrow();
        String uniqueVersion = "v9.9.9-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "version-filter-test.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", uniqueVersion)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_VER_TEST"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/firmware/by-version/{version}", uniqueVersion)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].version", is(uniqueVersion)));
    }

    @Test
    @DisplayName("PUT /api/firmware/{id} should update firmware metadata")
    void shouldUpdateFirmwareMetadata() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String version = "v6.0.0-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "update-meta-test.bin",
                "application/octet-stream",
                DUMMY_FIRMWARE_BYTES
        );

        String responseStr = mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_ORIGINAL")
                        .param("isGeneric", "false")
                        .param("description", "Original description"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String id = objectMapper.readTree(responseStr).get("id").asString();

        UpdateFirmwareRequest updateRequest = UpdateFirmwareRequest.builder()
                .isGeneric(true)
                .description("Updated production description")
                .build();

        mockMvc.perform(put("/api/firmware/{id}", id).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(id)))
                .andExpect(jsonPath("$.isGeneric", is(true)))
                .andExpect(jsonPath("$.description", is("Updated production description")));

        FirmwareImage reloaded = firmwareImageRepository.findById(UUID.fromString(id)).orElseThrow();
        assertThat(reloaded.getIsGeneric()).isTrue();
        assertThat(reloaded.getDescription()).isEqualTo("Updated production description");
    }

    @Test
    @DisplayName("DELETE /api/firmware/{id} should delete firmware record and file on disk")
    void shouldDeleteFirmwareSuccessfully() throws Exception {
        ChipType chipType = chipTypeRepository.findByName("NodeMCU-32S").orElseThrow();
        String version = "v7.0.0-" + UUID.randomUUID().toString().substring(0, 8);

        MockMultipartFile binFile = new MockMultipartFile(
                "file",
                "delete-test.bin",
                "application/octet-stream",
                "DELETE_ME_BINARY_DATA".getBytes()
        );

        String responseStr = mockMvc.perform(multipart("/api/firmware/upload").with(csrf())
                        .file(binFile)
                        .param("version", version)
                        .param("chipTypeId", chipType.getId().toString())
                        .param("signature", "SIG_DELETE_TEST"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String id = objectMapper.readTree(responseStr).get("id").asString();
        UUID firmwareId = UUID.fromString(id);

        FirmwareImage saved = firmwareImageRepository.findById(firmwareId).orElseThrow();
        Path filePath = Path.of(saved.getFilePath());
        assertThat(Files.exists(filePath)).isTrue();

        mockMvc.perform(delete("/api/firmware/{id}", id).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(firmwareImageRepository.findById(firmwareId)).isEmpty();
        assertThat(Files.exists(filePath)).isFalse();
    }

    @Test
    @DisplayName("DELETE /api/firmware/{id} should return 404 when not found")
    void shouldReturn404WhenDeletingNonExistentFirmware() throws Exception {
        UUID nonExistentId = UUID.randomUUID();

        mockMvc.perform(delete("/api/firmware/{id}", nonExistentId).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.message", containsString(nonExistentId.toString())));
    }
}
