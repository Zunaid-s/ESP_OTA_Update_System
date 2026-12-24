package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.dto.response.UpdateAssignmentResponse;
import com.juneth.ota_updates_backend.entity.*;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.exception.*;
import com.juneth.ota_updates_backend.mapper.UpdateAssignmentMapper;
import com.juneth.ota_updates_backend.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class UpdateAssignmentService {

    private final UpdateAssignmentRepository updateAssignmentRepository;
    private final UpdateAssignmentMapper updateAssignmentMapper;
    private final FirmwareImageRepository firmwareImageRepository;
    private final DeviceRepository deviceRepository;
    private final DeviceGroupRepository deviceGroupRepository;

    @Transactional(readOnly = true)
    public List<UpdateAssignmentResponse> getAllAssignments() {
        return updateAssignmentRepository.findAll().stream()
                .map(updateAssignmentMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public UpdateAssignmentResponse getById(UUID id) {
        return updateAssignmentRepository.findById(id)
                .map(updateAssignmentMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", id));
    }

    @Transactional
    public UpdateAssignmentResponse createAssignment(CreateUpdateAssignmentRequest request) {
        log.info("Creating update assignment: firmwareId='{}', deviceId='{}', groupId='{}'",
                request.firmwareImageId(), request.deviceId(), request.groupId());

        // 1. Validate required fields and mutually exclusive target
        if (request.firmwareImageId() == null) {
            throw new InvalidOperationException("Firmware image ID is required");
        }
        if (!request.isValidTarget()) {
            throw new InvalidOperationException("Either deviceId or groupId must be provided, but not both");
        }

        // 2. Validate firmware image exists and resolve its chip type
        FirmwareImage firmwareImage = firmwareImageRepository.findById(request.firmwareImageId())
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", request.firmwareImageId()));
        ChipType chipType = firmwareImage.getChipType();

        // 3. Validate target (device or group) and build entity
        UpdateAssignment assignment;
        if (request.deviceId() != null) {
            Device device = deviceRepository.findById(request.deviceId())
                    .orElseThrow(() -> new ResourceNotFoundException("Device", request.deviceId()));

            // Verify device's chip type matches firmware's chip type
            if (!device.getChipType().getId().equals(chipType.getId())) {
                throw new InvalidOperationException(
                        "Device chip type does not match firmware chip type. Device: " + device.getChipType().getName() +
                        ", Firmware: " + chipType.getName());
            }

            // Check for active assignments on this device
            List<UpdateAssignment> pendingAssignments = updateAssignmentRepository.findByDeviceIdAndStatus(
                    request.deviceId(), UpdateAssignmentStatus.PENDING);
            if (!pendingAssignments.isEmpty()) {
                throw new InvalidOperationException("Device already has a PENDING update assignment");
            }
            List<UpdateAssignment> inProgressAssignments = updateAssignmentRepository.findByDeviceIdAndStatus(
                    request.deviceId(), UpdateAssignmentStatus.IN_PROGRESS);
            if (!inProgressAssignments.isEmpty()) {
                throw new InvalidOperationException("Device already has an IN_PROGRESS update assignment");
            }

            assignment = updateAssignmentMapper.toEntity(device, null, firmwareImage);
        } else {
            DeviceGroup deviceGroup = deviceGroupRepository.findById(request.groupId())
                    .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", request.groupId()));

            // Check for active assignments on this group
            List<UpdateAssignment> pendingAssignments = updateAssignmentRepository.findByDeviceGroupIdAndStatus(
                    request.groupId(), UpdateAssignmentStatus.PENDING);
            if (!pendingAssignments.isEmpty()) {
                throw new InvalidOperationException("Group already has a PENDING update assignment");
            }
            List<UpdateAssignment> inProgressAssignments = updateAssignmentRepository.findByDeviceGroupIdAndStatus(
                    request.groupId(), UpdateAssignmentStatus.IN_PROGRESS);
            if (!inProgressAssignments.isEmpty()) {
                throw new InvalidOperationException("Group already has an IN_PROGRESS update assignment");
            }

            assignment = updateAssignmentMapper.toEntity(null, deviceGroup, firmwareImage);
        }

        // 4. Persist the assignment (status defaults to PENDING via mapper)
        UpdateAssignment saved = updateAssignmentRepository.save(assignment);
        log.info("Created update assignment ID: {} for firmware {}", saved.getId(), request.firmwareImageId());

        // 5. Return DTO response
        return updateAssignmentMapper.toResponse(saved);
    }
}
