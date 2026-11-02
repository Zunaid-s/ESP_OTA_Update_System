package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.UploadFirmwareMetadataRequest;
import com.juneth.ota_updates_backend.dto.response.FirmwareImageResponse;
import com.juneth.ota_updates_backend.service.FirmwareService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/firmware")
@RequiredArgsConstructor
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

    @GetMapping("/{id}")
    public ResponseEntity<FirmwareImageResponse> getFirmwareById(@PathVariable UUID id) {
        return ResponseEntity.ok(firmwareService.getFirmwareById(id));
    }
}
