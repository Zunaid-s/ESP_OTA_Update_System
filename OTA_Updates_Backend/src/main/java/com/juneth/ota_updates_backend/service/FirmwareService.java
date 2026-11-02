package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.UploadFirmwareMetadataRequest;
import com.juneth.ota_updates_backend.dto.response.FirmwareImageResponse;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.exception.DuplicateResourceException;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.mapper.FirmwareImageMapper;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class FirmwareService {

    private final FirmwareStorageService firmwareStorageService;
    private final FirmwareImageRepository firmwareImageRepository;
    private final ChipTypeRepository chipTypeRepository;
    private final FirmwareImageMapper firmwareImageMapper;

    @Transactional
    public FirmwareImageResponse uploadFirmware(MultipartFile file, UploadFirmwareMetadataRequest request) {
        log.info("Processing firmware upload: version='{}', chipTypeId='{}'", request.version(), request.chipTypeId());

        // 1. File null/empty check
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Firmware binary file cannot be empty");
        }

        // 2. Binary .bin extension check
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.toLowerCase().endsWith(".bin")) {
            throw new InvalidOperationException("Only .bin firmware binary files are supported");
        }

        // 3. Mandatory digital signature check
        if (request.signature() == null || request.signature().trim().isBlank()) {
            throw new InvalidOperationException("Firmware signature is mandatory. Unsigned firmware is rejected by nodes.");
        }

        // 4. Version required check
        if (request.version() == null || request.version().trim().isBlank()) {
            throw new InvalidOperationException("Firmware version is required");
        }

        // 5. Chip type ID required check
        if (request.chipTypeId() == null) {
            throw new InvalidOperationException("Chip type ID is required");
        }

        // 6. Verify chip type exists
        ChipType chipType = chipTypeRepository.findById(request.chipTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("ChipType", request.chipTypeId()));

        // 7. Check for duplicate version for the same chip type
        if (firmwareImageRepository.existsByChipTypeIdAndVersion(request.chipTypeId(), request.version().trim())) {
            throw new DuplicateResourceException("FirmwareImage", "version", request.version().trim());
        }

        // 8. Calculate SHA-256 checksum
        String checksum = firmwareStorageService.calculateSha256(file);
        log.info("Calculated SHA-256 for '{}': {}", originalFilename, checksum);

        // 9. Store file on local filesystem
        String storedFileName = UUID.randomUUID() + "_" + originalFilename;
        String savedFilePath = firmwareStorageService.store(file, storedFileName);

        // 10. Persist entity in database
        FirmwareImage firmwareImage = firmwareImageMapper.toEntity(
                request,
                chipType,
                originalFilename,
                savedFilePath,
                file.getSize(),
                checksum
        );

        FirmwareImage saved = firmwareImageRepository.save(firmwareImage);
        log.info("Saved firmware image ID: {} for version: {}", saved.getId(), saved.getVersion());

        return firmwareImageMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public FirmwareImageResponse getFirmwareById(UUID id) {
        return firmwareImageRepository.findById(id)
                .map(firmwareImageMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", id));
    }
}
