package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.dto.response.AssignmentConflictResponse;
import com.juneth.ota_updates_backend.dto.response.CheckForUpdateResponse;
import com.juneth.ota_updates_backend.dto.response.UpdateAssignmentResponse;
import com.juneth.ota_updates_backend.dto.response.UpdateNotificationPayload;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.FirmwareImage;
import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.entity.UpdateAssignmentTarget;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.exception.AssignmentConflictException;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.mapper.UpdateAssignmentMapper;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.FirmwareImageRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentRepository;
import com.juneth.ota_updates_backend.repository.UpdateAssignmentTargetRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class UpdateAssignmentService {

    /**
     * Statuses that occupy a device for a given board. CANCELLED, COMPLETED, FAILED and
     * ROLLED_BACK are terminal and free the target.
     */
    private static final List<UpdateAssignmentStatus> ACTIVE_STATUSES =
            List.of(UpdateAssignmentStatus.PENDING, UpdateAssignmentStatus.IN_PROGRESS);

    private final UpdateAssignmentRepository updateAssignmentRepository;
    private final UpdateAssignmentTargetRepository updateAssignmentTargetRepository;
    private final UpdateAssignmentMapper updateAssignmentMapper;
    private final FirmwareImageRepository firmwareImageRepository;
    private final DeviceRepository deviceRepository;
    private final DeviceGroupRepository deviceGroupRepository;
    private final MqttPublisherService mqttPublisherService;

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

    /**
     * All assignments targeting a group, newest first.
     */
    @Transactional(readOnly = true)
    public List<UpdateAssignmentResponse> getByGroup(UUID groupId) {
        DeviceGroup group = deviceGroupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", groupId));
        log.info("Listing update assignments for group '{}'", group.getName());
        return updateAssignmentRepository.findByDeviceGroupIdOrderByCreatedAtDesc(groupId).stream()
                .map(updateAssignmentMapper::toResponse)
                .toList();
    }

    /**
     * Every assignment that reaches a device: assigned directly, or through any group the
     * device belongs to. Newest first.
     */
    @Transactional(readOnly = true)
    public List<UpdateAssignmentResponse> getByDevice(UUID deviceId) {
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device", deviceId));
        log.info("Listing update assignments for device '{}'", device.getName());
        return updateAssignmentRepository.findAllAssignmentsForDevice(deviceId).stream()
                .map(updateAssignmentMapper::toResponse)
                .toList();
    }

    /**
     * Checks whether the authenticated node has a pending, non-archived update matching its board.
     * Returns {@link CheckForUpdateResponse#noUpdate()} when none is queued or the device is archived.
     */
    @Transactional(readOnly = true)
    public CheckForUpdateResponse checkForUpdate(Device device) {
        if (device == null || device.isArchived()) {
            return CheckForUpdateResponse.noUpdate();
        }

        List<UpdateAssignment> pending = updateAssignmentRepository.findPendingAssignmentsForDeviceAndChipType(
                device.getId(), device.getChipType().getId(), UpdateAssignmentStatus.PENDING);

        if (pending.isEmpty()) {
            return CheckForUpdateResponse.noUpdate();
        }

        UpdateAssignment latest = pending.getFirst();
        FirmwareImage firmware = latest.getFirmwareImage();
        return CheckForUpdateResponse.builder()
                .updateAvailable(true)
                .assignmentId(latest.getId())
                .firmwareImageId(firmware.getId())
                .version(firmware.getVersion())
                .chipTypeName(firmware.getChipType().getName())
                .fileSize(firmware.getFileSize())
                .checksum(firmware.getChecksum())
                .signature(firmware.getSignature())
                .description(firmware.getDescription())
                .build();
    }

    /**
     * Withdraws a queued assignment before any node picks it up.
     *
     * <p>Only PENDING assignments are cancellable. An IN_PROGRESS assignment belongs to a
     * node that is already flashing; cancelling the row would strand it with nothing to
     * report against, so it is left alone to finish and write its outcome to
     * update history. The row is kept with status CANCELLED for audit rather than deleted.</p>
     */
    @Transactional
    public UpdateAssignmentResponse cancelAssignment(UUID id) {
        log.info("Cancelling update assignment ID: {}", id);
        UpdateAssignment assignment = updateAssignmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", id));

        if (assignment.getStatus() != UpdateAssignmentStatus.PENDING) {
            throw new InvalidOperationException(
                    "Only PENDING update assignments can be cancelled. This assignment is "
                            + assignment.getStatus() + ", and an update already in progress will report its "
                            + "outcome to update history instead.");
        }

        assignment.setStatus(UpdateAssignmentStatus.CANCELLED);
        UpdateAssignment saved = updateAssignmentRepository.save(assignment);
        log.info("Cancelled update assignment ID: {}", saved.getId());
        return updateAssignmentMapper.toResponse(saved);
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
        if (firmwareImage.isArchived()) {
            throw new InvalidOperationException(
                    "Firmware image '" + firmwareImage.getVersion() + "' is archived and cannot be deployed.");
        }
        ChipType chipType = firmwareImage.getChipType();

        return request.deviceId() != null
                ? createForDevice(request, firmwareImage, chipType)
                : createForGroup(request, firmwareImage, chipType);
    }

    // ---------------------------------------------------------------------------------------
    // Individual device target
    // ---------------------------------------------------------------------------------------

    private UpdateAssignmentResponse createForDevice(
            CreateUpdateAssignmentRequest request, FirmwareImage firmwareImage, ChipType chipType) {

        Device device = deviceRepository.findById(request.deviceId())
                .orElseThrow(() -> new ResourceNotFoundException("Device", request.deviceId()));

        if (device.isArchived()) {
            throw new InvalidOperationException(
                    "Device '" + device.getName() + "' is archived and cannot receive new update assignments.");
        }

        if (!device.getChipType().getId().equals(chipType.getId())) {
            throw new InvalidOperationException(
                    "Device chip type does not match firmware chip type. Device: "
                            + device.getChipType().getName() + ", Firmware: " + chipType.getName());
        }

        // A device is busy if it already has an active rollout for this board, whether that
        // came from a direct assignment or from any group it belongs to.
        List<UpdateAssignment> competing = updateAssignmentRepository.findCompetingAssignments(
                Set.of(device.getId()), chipType.getId(), ACTIVE_STATUSES);

        if (!competing.isEmpty()) {
            rejectInProgress(competing, chipType);
            if (!request.isConfirmOverride()) {
                List<AssignmentConflictResponse.BusyAssignment> busy =
                        describeBusy(competing, Set.of(device.getId()));
                throw new AssignmentConflictException(AssignmentConflictResponse.builder()
                        .message("Device '" + device.getName() + "' already has an active update assignment for "
                                + "board " + chipType.getName() + " (" + summarise(competing) + "). "
                                + "Set confirmOverride=true to cancel it and apply this update instead.")
                        .overridePossible(true)
                        .busyAssignments(busy)
                        .compatibleDeviceCount(1L)
                        .requiredConfirmations(List.of(AssignmentConflictResponse.CONFIRM_OVERRIDE))
                        .build());
            }
            cancelPending(competing, "overridden by a new assignment for device " + device.getName());
        }

        UpdateAssignment saved = updateAssignmentRepository.save(
                updateAssignmentMapper.toEntity(device, null, firmwareImage));
        snapshotTargets(saved, List.of(device));
        publishAfterCommit(saved, List.of(device.getId()));
        log.info("Created device update assignment ID: {} for firmware {}", saved.getId(), firmwareImage.getVersion());
        return updateAssignmentMapper.toResponse(saved);
    }

    // ---------------------------------------------------------------------------------------
    // Device group target
    // ---------------------------------------------------------------------------------------

    private UpdateAssignmentResponse createForGroup(
            CreateUpdateAssignmentRequest request, FirmwareImage firmwareImage, ChipType chipType) {

        DeviceGroup group = deviceGroupRepository.findById(request.groupId())
                .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", request.groupId()));

        if (group.isArchived()) {
            throw new InvalidOperationException(
                    "Group '" + group.getName() + "' is archived and cannot receive new update assignments.");
        }

        List<Device> members = deviceRepository.findByDeviceGroupsId(group.getId()).stream()
                .filter(member -> !member.isArchived())
                .toList();

        // Only members that run the board this firmware was built for can take this rollout.
        List<Device> compatible = members.stream()
                .filter(member -> member.getChipType().getId().equals(chipType.getId()))
                .toList();
        List<Device> uncovered = members.stream()
                .filter(member -> !member.getChipType().getId().equals(chipType.getId()))
                .toList();

        if (members.isEmpty()) {
            throw new InvalidOperationException(
                    "Group '" + group.getName() + "' has no member devices, so this firmware would update "
                            + "nothing. Add devices to the group or target a different group.");
        }

        if (compatible.isEmpty()) {
            throw new InvalidOperationException(
                    "No member of group '" + group.getName() + "' runs board " + chipType.getName()
                            + ", so this firmware would update nothing. This group's members run "
                            + boardNames(members) + ". Upload firmware for those boards, add "
                            + chipType.getName() + " devices to the group, or target a different group.");
        }

        Set<UUID> compatibleIds = new LinkedHashSet<>(compatible.stream().map(Device::getId).toList());
        List<UpdateAssignment> competing = updateAssignmentRepository.findCompetingAssignments(
                compatibleIds, chipType.getId(), ACTIVE_STATUSES);

        boolean hasBusy = !competing.isEmpty();
        boolean hasUncovered = !uncovered.isEmpty();

        if (hasBusy) {
            rejectInProgress(competing, chipType);
        }

        if (hasBusy || hasUncovered) {
            boolean overrideConfirmed = !hasBusy || request.isConfirmOverride();
            boolean uncoveredConfirmed = !hasUncovered || request.isConfirmUncoveredBoards();

            if (!overrideConfirmed || !uncoveredConfirmed) {
                List<String> required = new ArrayList<>();
                if (!overrideConfirmed) {
                    required.add(AssignmentConflictResponse.CONFIRM_OVERRIDE);
                }
                if (!uncoveredConfirmed) {
                    required.add(AssignmentConflictResponse.CONFIRM_UNCOVERED);
                }

                throw new AssignmentConflictException(AssignmentConflictResponse.builder()
                        .message(describeGroupConflict(group, chipType, competing, uncovered, compatible.size()))
                        .overridePossible(!hasBusy || competing.stream().noneMatch(
                                a -> a.getStatus() == UpdateAssignmentStatus.IN_PROGRESS))
                        .busyAssignments(describeBusy(competing, compatibleIds))
                        .uncoveredDevices(uncovered.stream()
                                .map(member -> AssignmentConflictResponse.UncoveredDevice.builder()
                                        .deviceId(member.getId())
                                        .deviceName(member.getName())
                                        .chipTypeName(member.getChipType().getName())
                                        .build())
                                .toList())
                        .compatibleDeviceCount((long) compatible.size())
                        .requiredConfirmations(required)
                        .build());
            }

            cancelPending(competing, "overridden by a new assignment for group " + group.getName());
        }

        if (hasUncovered) {
            log.warn("Group '{}' has {} member(s) with no firmware for this rollout; they will be skipped: {}",
                    group.getName(), uncovered.size(), boardNames(uncovered));
        }

        UpdateAssignment saved = updateAssignmentRepository.save(
                updateAssignmentMapper.toEntity(null, group, firmwareImage));
        snapshotTargets(saved, compatible);
        publishAfterCommit(saved, compatibleIds);
        log.info("Created group update assignment ID: {} for group '{}' and firmware {} ({} target device(s))",
                saved.getId(), group.getName(), firmwareImage.getVersion(), compatible.size());
        return updateAssignmentMapper.toResponse(saved);
    }

    private String describeGroupConflict(
            DeviceGroup group, ChipType chipType, List<UpdateAssignment> competing,
            List<Device> uncovered, int compatibleCount) {

        List<String> parts = new ArrayList<>();

        if (!competing.isEmpty()) {
            parts.add("Board " + chipType.getName() + " in group '" + group.getName() + "' already has an "
                    + "active update assignment (" + summarise(competing) + "). Set confirmOverride=true to cancel "
                    + "it and apply this update instead.");
        }

        if (!uncovered.isEmpty()) {
            parts.add("Group '" + group.getName() + "' also has " + uncovered.size() + " member(s) running "
                    + boardNames(uncovered) + ", which this firmware does not cover. Set "
                    + "confirmUncoveredBoards=true to update only the " + compatibleCount
                    + " compatible member(s), or upload firmware for those boards first.");
        }

        return String.join(" ", parts);
    }

    // ---------------------------------------------------------------------------------------
    // Target snapshot & MQTT notification helpers
    // ---------------------------------------------------------------------------------------

    private void snapshotTargets(UpdateAssignment assignment, List<Device> targetDevices) {
        List<UpdateAssignmentTarget> targets = targetDevices.stream()
                .map(device -> UpdateAssignmentTarget.builder()
                        .updateAssignment(assignment)
                        .device(device)
                        .chipTypeName(device.getChipType().getName())
                        .build())
                .toList();
        updateAssignmentTargetRepository.saveAll(targets);
    }

    private void publishAfterCommit(UpdateAssignment assignment, Collection<UUID> targetDeviceIds) {
        UpdateNotificationPayload payload = mqttPublisherService.buildPayload(assignment);
        List<UUID> deviceIdSnapshot = List.copyOf(targetDeviceIds);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    mqttPublisherService.publishToDevices(deviceIdSnapshot, payload);
                }
            });
        } else {
            mqttPublisherService.publishToDevices(deviceIdSnapshot, payload);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Conflict helpers
    // ---------------------------------------------------------------------------------------

    /**
     * An update already being applied cannot be cancelled: the node is mid-flash and must be
     * allowed to finish and record its outcome. No confirmation unlocks this.
     */
    private void rejectInProgress(List<UpdateAssignment> competing, ChipType chipType) {
        List<UpdateAssignment> inProgress = competing.stream()
                .filter(a -> a.getStatus() == UpdateAssignmentStatus.IN_PROGRESS)
                .toList();

        if (inProgress.isEmpty()) {
            return;
        }

        String targets = inProgress.stream()
                .map(this::describeTarget)
                .reduce((a, b) -> a + ", " + b)
                .orElse("one or more targets");

        throw new AssignmentConflictException(AssignmentConflictResponse.builder()
                .message("An update for board " + chipType.getName() + " is already in progress for "
                        + targets + ". An update in progress cannot be cancelled or overridden — it will report "
                        + "its outcome to update history. Retry once it finishes.")
                .overridePossible(false)
                .busyAssignments(describeBusy(inProgress, Set.of()))
                .requiredConfirmations(List.of())
                .build());
    }

    /**
     * Marks every PENDING assignment in the list as CANCELLED, keeping the row for audit.
     */
    private void cancelPending(List<UpdateAssignment> competing, String reason) {
        List<UpdateAssignment> pending = competing.stream()
                .filter(a -> a.getStatus() == UpdateAssignmentStatus.PENDING)
                .toList();

        for (UpdateAssignment assignment : pending) {
            assignment.setStatus(UpdateAssignmentStatus.CANCELLED);
            log.info("Assignment {} marked CANCELLED: {}", assignment.getId(), reason);
        }
        updateAssignmentRepository.saveAll(pending);
    }

    /**
     * Expands competing assignments into one entry per device they actually block, so the
     * caller sees the busy boards by name rather than only assignment IDs.
     *
     * @param blockedIds the devices the conflict query matched on, which is exactly the set
     *                   of devices each returned assignment reaches
     */
    private List<AssignmentConflictResponse.BusyAssignment> describeBusy(
            List<UpdateAssignment> competing, Set<UUID> blockedIds) {

        List<AssignmentConflictResponse.BusyAssignment> busy = new ArrayList<>();

        for (UpdateAssignment assignment : competing) {
            String assignmentStatus = assignment.getStatus().toString();
            String firmwareVersion = assignment.getFirmwareImage() != null
                    ? assignment.getFirmwareImage().getVersion() : null;

            if (assignment.getDevice() != null) {
                Device blocked = assignment.getDevice();
                busy.add(busyEntry(blocked, assignment, assignmentStatus, firmwareVersion, "DIRECT"));
                continue;
            }

            DeviceGroup coveringGroup = assignment.getDeviceGroup();
            if (coveringGroup == null) {
                continue;
            }

            String source = "GROUP:" + coveringGroup.getName();
            deviceRepository.findByDeviceGroupsId(coveringGroup.getId()).stream()
                    .filter(member -> blockedIds.contains(member.getId()))
                    .forEach(blocked -> busy.add(
                            busyEntry(blocked, assignment, assignmentStatus, firmwareVersion, source)));
        }

        busy.sort(Comparator.comparing(AssignmentConflictResponse.BusyAssignment::deviceName));
        return busy;
    }

    private AssignmentConflictResponse.BusyAssignment busyEntry(
            Device blocked, UpdateAssignment assignment, String assignmentStatus,
            String firmwareVersion, String source) {

        return AssignmentConflictResponse.BusyAssignment.builder()
                .deviceId(blocked.getId())
                .deviceName(blocked.getName())
                .chipTypeName(blocked.getChipType().getName())
                .assignmentId(assignment.getId())
                .assignmentStatus(assignmentStatus)
                .firmwareVersion(firmwareVersion)
                .source(source)
                .build();
    }

    private String describeTarget(UpdateAssignment assignment) {
        if (assignment.getDevice() != null) {
            return "device '" + assignment.getDevice().getName() + "'";
        }
        if (assignment.getDeviceGroup() != null) {
            return "group '" + assignment.getDeviceGroup().getName() + "'";
        }
        return "assignment " + assignment.getId();
    }

    private String summarise(List<UpdateAssignment> assignments) {
        return assignments.stream()
                .map(a -> a.getStatus() + " via " + describeTarget(a)
                        + (a.getFirmwareImage() != null ? " (firmware " + a.getFirmwareImage().getVersion() + ")" : ""))
                .reduce((a, b) -> a + "; " + b)
                .orElse("none");
    }

    private String boardNames(List<Device> devices) {
        return devices.stream()
                .map(device -> device.getChipType().getName())
                .distinct()
                .sorted()
                .reduce((a, b) -> a + ", " + b)
                .orElse("");
    }
}
