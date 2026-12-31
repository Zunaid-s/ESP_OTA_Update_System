package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.CreateDeviceRequest;
import com.juneth.ota_updates_backend.dto.request.UpdateDeviceRequest;
import com.juneth.ota_updates_backend.dto.response.DeviceResponse;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.PairingSession;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.exception.DuplicateResourceException;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.mapper.DeviceMapper;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.PairingSessionRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentTargetRepository;
import com.juneth.ota_updates_backend.repository.UpdateHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class DeviceService {

    private final DeviceRepository deviceRepository;
    private final ChipTypeRepository chipTypeRepository;
    private final DeviceGroupRepository deviceGroupRepository;
    private final UpdateAssignmentRepository updateAssignmentRepository;
    private final UpdateAssignmentTargetRepository updateAssignmentTargetRepository;
    private final UpdateHistoryRepository updateHistoryRepository;
    private final PairingSessionRepository pairingSessionRepository;
    private final DeviceMapper deviceMapper;

    @Transactional
    public DeviceResponse createDevice(CreateDeviceRequest request) {
        log.info("Creating device: {}", request.name());

        String normalizedMac = request.macAddress().toUpperCase();
        if (deviceRepository.existsByMacAddress(normalizedMac)) {
            throw new DuplicateResourceException("Device", "macAddress", normalizedMac);
        }

        ChipType chipType = chipTypeRepository.findById(request.chipTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("ChipType", request.chipTypeId()));

        // Generate unique API key
        String apiKey = UUID.randomUUID().toString();
        while (deviceRepository.existsByApiKey(apiKey)) {
            apiKey = UUID.randomUUID().toString();
        }

        // Resolve groups if specified
        Set<DeviceGroup> groups = new HashSet<>();
        if (request.groupIds() != null && !request.groupIds().isEmpty()) {
            for (UUID groupId : request.groupIds()) {
                DeviceGroup group = deviceGroupRepository.findById(groupId)
                        .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", groupId));
                groups.add(group);
            }
        }

        Device device = deviceMapper.toEntity(request, chipType, groups, apiKey);
        Device saved = deviceRepository.save(device);
        log.info("Created device '{}' with ID: {} and MAC: {}", saved.getName(), saved.getId(), saved.getMacAddress());
        return deviceMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<DeviceResponse> getAllDevices() {
        return deviceRepository.findAll().stream()
                .map(deviceMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public DeviceResponse getDeviceById(UUID id) {
        return deviceRepository.findById(id)
                .map(deviceMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("Device", id));
    }

    @Transactional(readOnly = true)
    public DeviceResponse getDeviceByMacAddress(String macAddress) {
        String normalizedMac = macAddress.toUpperCase();
        return deviceRepository.findByMacAddress(normalizedMac)
                .map(deviceMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("Device with MAC address: " + normalizedMac));
    }

    @Transactional(readOnly = true)
    public DeviceResponse getDeviceByApiKey(String apiKey) {
        return deviceRepository.findByApiKey(apiKey)
                .map(deviceMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("Device with API key: " + apiKey));
    }

    @Transactional
    public DeviceResponse updateDevice(UUID id, UpdateDeviceRequest request) {
        log.info("Updating device ID: {}", id);
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Device", id));

        deviceMapper.updateEntity(device, request);
        Device updated = deviceRepository.save(device);
        log.info("Updated device ID: {}", id);
        return deviceMapper.toResponse(updated);
    }

    @Transactional
    public DeviceResponse addToGroup(UUID deviceId, UUID groupId) {
        log.info("Adding device {} to group {}", deviceId, groupId);
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device", deviceId));
        DeviceGroup group = deviceGroupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", groupId));

        if (device.getDeviceGroups().contains(group)) {
            throw new InvalidOperationException("Device is already a member of this group");
        }

        device.getDeviceGroups().add(group);
        Device saved = deviceRepository.save(device);
        log.info("Added device {} to group {}", deviceId, groupId);
        return deviceMapper.toResponse(saved);
    }

    @Transactional
    public DeviceResponse removeFromGroup(UUID deviceId, UUID groupId) {
        log.info("Removing device {} from group {}", deviceId, groupId);
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device", deviceId));
        DeviceGroup group = deviceGroupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", groupId));

        if (!device.getDeviceGroups().contains(group)) {
            throw new InvalidOperationException("Device is not a member of this group");
        }

        device.getDeviceGroups().remove(group);
        Device saved = deviceRepository.save(device);
        log.info("Removed device {} from group {}", deviceId, groupId);
        return deviceMapper.toResponse(saved);
    }

    @Transactional
    public void deleteDevice(UUID id) {
        log.info("Deleting device ID: {}", id);
        Device device = deviceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Device", id));

        List<UpdateAssignment> pending = updateAssignmentRepository.findByDeviceIdAndStatus(id, UpdateAssignmentStatus.PENDING);
        List<UpdateAssignment> inProgress = updateAssignmentRepository.findByDeviceIdAndStatus(id, UpdateAssignmentStatus.IN_PROGRESS);

        if (!pending.isEmpty() || !inProgress.isEmpty()) {
            throw new InvalidOperationException("Cannot delete Device because it has active update assignments");
        }

        if (updateHistoryRepository.existsByDeviceId(id)) {
            throw new InvalidOperationException(
                    "Cannot permanently delete Device because it has update history records. Archive it instead.");
        }

        // Remove frozen target snapshots and non-active direct assignments that have no history audit trail.
        List<UpdateAssignment> directAssignments = updateAssignmentRepository.findByDeviceId(id);
        for (UpdateAssignment assignment : directAssignments) {
            if (updateHistoryRepository.countByUpdateAssignmentId(assignment.getId()) > 0) {
                throw new InvalidOperationException(
                        "Cannot permanently delete Device because an assignment referencing it has update history records.");
            }
        }
        updateAssignmentTargetRepository.deleteByDeviceId(id);
        if (!directAssignments.isEmpty()) {
            updateAssignmentRepository.deleteAll(directAssignments);
        }
        updateAssignmentTargetRepository.flush();
        updateAssignmentRepository.flush();

        // Unlink any pairing sessions referencing this device while keeping the CLAIMED audit record.
        List<PairingSession> linkedSessions = pairingSessionRepository.findByDeviceId(id);
        if (!linkedSessions.isEmpty()) {
            for (PairingSession session : linkedSessions) {
                session.setDevice(null);
            }
            pairingSessionRepository.saveAllAndFlush(linkedSessions);
        }

        deviceRepository.delete(device);
        log.info("Deleted device ID: {}", id);
    }
}
