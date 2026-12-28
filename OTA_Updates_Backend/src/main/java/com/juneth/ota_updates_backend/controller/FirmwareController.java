package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.juneth.ota_updates_backend.dto.request.UpdateFirmwareRequest;
import com.juneth.ota_updates_backend.dto.request.UploadFirmwareMetadataRequest;
import com.juneth.ota_updates_backend.dto.response.FirmwareImageResponse;
import com.juneth.ota_updates_backend.service.FirmwareService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/firmware")
@RequiredArgsConstructor
@Tag(name = "Firmware", description = "Signed .bin firmware upload, metadata management, and safe deletion")
@SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
public class FirmwareController {

    private final FirmwareService firmwareService;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FirmwareImageResponse> uploadFirmware(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "version", required = false) String version,
            @RequestParam(value = "chipTypeId", required = false) UUID chipTypeId,
            @RequestParam(value = "signature", required = false) String signature,
            @RequestParam(value = "isGeneric", required = false, defaultValue = "false") Boolean isGeneric,
            @RequestParam(value = "description", required = false) String description,
            @RequestPart(value = "metadata", required = false) UploadFirmwareMetadataRequest metadata
    ) {
        UploadFirmwareMetadataRequest effectiveMetadata;
        if (metadata != null) {
            effectiveMetadata = metadata;
        } else {
            effectiveMetadata = UploadFirmwareMetadataRequest.builder()
                    .version(version)
                    .chipTypeId(chipTypeId)
                    .signature(signature)
                    .isGeneric(isGeneric)
                    .description(description)
                    .build();
        }

        FirmwareImageResponse response = firmwareService.uploadFirmware(file, effectiveMetadata);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<FirmwareImageResponse>> getAllFirmware() {
        return ResponseEntity.ok(firmwareService.getAllFirmware());
    }

    @GetMapping("/{id}")
    public ResponseEntity<FirmwareImageResponse> getFirmwareById(@PathVariable UUID id) {
        return ResponseEntity.ok(firmwareService.getFirmwareById(id));
    }

    @GetMapping("/by-chip-type/{chipTypeId}")
    public ResponseEntity<List<FirmwareImageResponse>> getFirmwareByChipTypeId(@PathVariable UUID chipTypeId) {
        return ResponseEntity.ok(firmwareService.getFirmwareByChipTypeId(chipTypeId));
    }

    @GetMapping("/by-version/{version}")
    public ResponseEntity<List<FirmwareImageResponse>> getFirmwareByVersion(@PathVariable String version) {
        return ResponseEntity.ok(firmwareService.getFirmwareByVersion(version));
    }

    @PutMapping("/{id}")
    public ResponseEntity<FirmwareImageResponse> updateFirmware(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateFirmwareRequest request) {
        return ResponseEntity.ok(firmwareService.updateFirmware(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteFirmware(@PathVariable UUID id) {
        firmwareService.deleteFirmware(id);
        return ResponseEntity.noContent().build();
    }
}
