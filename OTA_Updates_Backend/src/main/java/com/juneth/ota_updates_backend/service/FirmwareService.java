package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.UpdateFirmwareRequest;
import com.juneth.ota_updates_backend.dto.request.UploadFirmwareMetadataRequest;
import com.juneth.ota_updates_backend.dto.response.FirmwareImageResponse;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.exception.DuplicateResourceException;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.mapper.FirmwareImageMapper;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class FirmwareService {

    private static final List<UpdateAssignmentStatus> ACTIVE_STATUSES =
            List.of(UpdateAssignmentStatus.PENDING, UpdateAssignmentStatus.IN_PROGRESS);

    private final FirmwareStorageService firmwareStorageService;
    private final FirmwareSignatureService firmwareSignatureService;
    private final FirmwareImageRepository firmwareImageRepository;
    private final ChipTypeRepository chipTypeRepository;
    private final DeviceRepository deviceRepository;
    private final UpdateAssignmentRepository updateAssignmentRepository;
    private final UpdateHistoryRepository updateHistoryRepository;
    private final FirmwareImageMapper firmwareImageMapper;

    public record FirmwareDownload(FirmwareImage firmware, Resource resource, long contentLength) {}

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

        // 8. Validate firmware size against chip type flash size
        long fileSize = file.getSize();
        long maxFlashSize = chipType.getFlashSize() != null ? chipType.getFlashSize().longValue() : Long.MAX_VALUE;
        if (fileSize > maxFlashSize) {
            throw new InvalidOperationException(
                    "Firmware file size (" + fileSize + " bytes) exceeds chip type flash size limit (" + maxFlashSize + " bytes). " +
                    "This chip type cannot accommodate firmware this large."
            );
        }

        // 9. Cryptographically verify ECDSA P-256 + SHA-256 signature (when enabled)
        firmwareSignatureService.verifySignature(file, request.signature());

        // 10. Calculate SHA-256 checksum
        String checksum = firmwareStorageService.calculateSha256(file);
        log.info("Calculated SHA-256 for '{}': {}", originalFilename, checksum);

        // 11. Store file on local filesystem
        String storedFileName = UUID.randomUUID() + "_" + originalFilename;
        String savedFilePath = firmwareStorageService.store(file, storedFileName);

        // 12. Persist entity in database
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
    public List<FirmwareImageResponse> getAllFirmware() {
        return firmwareImageRepository.findAll().stream()
                .map(firmwareImageMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public FirmwareImageResponse getFirmwareById(UUID id) {
        return firmwareImageRepository.findById(id)
                .map(firmwareImageMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", id));
    }

    @Transactional(readOnly = true)
    public List<FirmwareImageResponse> getFirmwareByChipTypeId(UUID chipTypeId) {
        if (!chipTypeRepository.existsById(chipTypeId)) {
            throw new ResourceNotFoundException("ChipType", chipTypeId);
        }
        return firmwareImageRepository.findByChipTypeId(chipTypeId).stream()
                .map(firmwareImageMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FirmwareImageResponse> getFirmwareByVersion(String version) {
        return firmwareImageRepository.findByVersion(version).stream()
                .map(firmwareImageMapper::toResponse)
                .toList();
    }

    @Transactional
    public FirmwareImageResponse updateFirmware(UUID id, UpdateFirmwareRequest request) {
        log.info("Updating firmware image ID: {}", id);
        FirmwareImage firmwareImage = firmwareImageRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", id));

        firmwareImageMapper.updateEntity(firmwareImage, request);
        FirmwareImage updated = firmwareImageRepository.save(firmwareImage);
        log.info("Updated firmware image ID: {}", id);
        return firmwareImageMapper.toResponse(updated);
    }

    @Transactional
    public FirmwareDownload loadFirmwareForDevice(UUID firmwareId, Device device) {
        if (device.isArchived()) {
            throw new InvalidOperationException(
                    "Device '" + device.getName() + "' is archived and cannot download firmware.");
        }

        FirmwareImage firmware = firmwareImageRepository.findById(firmwareId)
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", firmwareId));

        if (firmware.isArchived()) {
            throw new InvalidOperationException(
                    "Firmware image '" + firmware.getVersion() + "' is archived and unavailable for download.");
        }

        if (!device.getChipType().getId().equals(firmware.getChipType().getId())) {
            throw new InvalidOperationException(
                    "Device chip type (" + device.getChipType().getName()
                            + ") does not match firmware chip type (" + firmware.getChipType().getName() + ").");
        }

        boolean assigned = updateAssignmentRepository.existsActiveAssignmentForDeviceAndFirmware(
                device.getId(), firmwareId, ACTIVE_STATUSES);
        if (!assigned) {
            throw new AccessDeniedException(
                    "Device '" + device.getName() + "' does not have an active assignment for firmware " + firmwareId);
        }

        if (firmware.getFilePath() == null || firmware.getFilePath().isBlank()) {
            throw new ResourceNotFoundException("Firmware binary path not set for firmware: " + firmwareId);
        }

        Resource resource = firmwareStorageService.loadAsResource(firmware.getFilePath());
        long contentLength;
        try {
            contentLength = resource.contentLength();
        } catch (IOException e) {
            throw new InvalidOperationException("Failed to determine firmware file size: " + e.getMessage());
        }

        device.setLastSeenAt(LocalDateTime.now());
        deviceRepository.save(device);
        log.info("Serving firmware {} (v{}, {} bytes) to device '{}'",
                firmwareId, firmware.getVersion(), contentLength, device.getName());

        return new FirmwareDownload(firmware, resource, contentLength);
    }

    @Transactional
    public void deleteFirmware(UUID id) {
        log.info("Deleting firmware image ID: {}", id);
        FirmwareImage firmwareImage = firmwareImageRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", id));

        // 1. Safety check for active update assignments
        boolean hasPending = updateAssignmentRepository.existsByFirmwareImageIdAndStatus(id, UpdateAssignmentStatus.PENDING);
        boolean hasInProgress = updateAssignmentRepository.existsByFirmwareImageIdAndStatus(id, UpdateAssignmentStatus.IN_PROGRESS);

        if (hasPending || hasInProgress) {
            throw new InvalidOperationException("Cannot delete firmware image because it has active update assignments");
        }

        // 2. Safety check for existing assignments or history records
        if (updateAssignmentRepository.existsByFirmwareImageId(id)) {
            throw new InvalidOperationException("Cannot delete firmware image because it is referenced by update assignments");
        }

        if (updateHistoryRepository.existsByFirmwareImageId(id)) {
            throw new InvalidOperationException("Cannot delete firmware image because it is referenced in update history");
        }

        // 3. Remove physical file from filesystem if present
        if (firmwareImage.getFilePath() != null) {
            try {
                Path filePath = Path.of(firmwareImage.getFilePath());
                Files.deleteIfExists(filePath);
                log.info("Deleted physical binary file at: {}", filePath);
            } catch (IOException e) {
                log.warn("Failed to delete physical file: {}", firmwareImage.getFilePath(), e);
            }
        }

        // 4. Delete entity from database
        firmwareImageRepository.delete(firmwareImage);
        log.info("Deleted firmware image record ID: {}", id);
    }
}
