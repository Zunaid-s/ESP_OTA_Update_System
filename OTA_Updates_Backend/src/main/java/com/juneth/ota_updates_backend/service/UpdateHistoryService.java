package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.RecordUpdateProgressRequest;
import com.juneth.ota_updates_backend.dto.response.AssignmentOutcomeResponse;
import com.juneth.ota_updates_backend.dto.response.UpdateHistoryResponse;
import com.juneth.ota_updates_backend.entity.*;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.mapper.UpdateHistoryMapper;
import com.juneth.ota_updates_backend.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class UpdateHistoryService {

    private static final List<UpdateHistoryStatus> OPEN_STATUSES =
            List.of(UpdateHistoryStatus.STARTED, UpdateHistoryStatus.DOWNLOADING,
                    UpdateHistoryStatus.DOWNLOADED, UpdateHistoryStatus.APPLYING);

    private final UpdateHistoryRepository historyRepository;
    private final UpdateAssignmentRepository assignmentRepository;
    private final UpdateAssignmentTargetRepository targetRepository;
    private final FirmwareImageRepository firmwareImageRepository;
    private final DeviceRepository deviceRepository;
    private final UpdateHistoryMapper historyMapper;

    @Transactional(readOnly = true)
    public Device resolveDevice(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
        return deviceRepository.findByApiKey(apiKey).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<UpdateHistoryResponse> getAllHistory() {
        return historyRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(historyMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public UpdateHistoryResponse getById(UUID id) {
        return historyRepository.findById(id)
                .map(historyMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateHistory", id));
    }

    @Transactional(readOnly = true)
    public List<UpdateHistoryResponse> getByDevice(UUID deviceId) {
        return historyRepository.findByDeviceIdOrderByCreatedAtDesc(deviceId).stream()
                .map(historyMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UpdateHistoryResponse> getByAssignment(UUID assignmentId) {
        return historyRepository.findAllForAssignment(assignmentId).stream()
                .map(historyMapper::toResponse)
                .toList();
    }

    @Transactional
    public UpdateHistoryResponse recordProgress(RecordUpdateProgressRequest request, Device device) {
        if (request.assignmentId() == null) {
            throw new InvalidOperationException("Assignment ID is required to record update progress");
        }
        if (request.firmwareImageId() == null) {
            throw new InvalidOperationException("Firmware image ID is required to record update progress");
        }
        if (request.status() == null) {
            throw new InvalidOperationException("Update history status is required");
        }

        UpdateAssignment assignment = assignmentRepository.findById(request.assignmentId())
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", request.assignmentId()));

        FirmwareImage firmwareImage = firmwareImageRepository.findById(request.firmwareImageId())
                .orElseThrow(() -> new ResourceNotFoundException("FirmwareImage", request.firmwareImageId()));

        // Find the device's most recent non-terminal history row, if any
        List<UpdateHistory> openRows = historyRepository.findByDeviceIdOrderByCreatedAtDesc(device.getId());
        UpdateHistory open = null;
        for (UpdateHistory row : openRows) {
            if (!isTerminal(row.getStatus())) {
                open = row;
                break;
            }
        }

        UpdateHistory saved;
        if (open != null) {
            // If new status is STARTED and abandonPrevious is true, close old row as FAILED
            if (request.status() == UpdateHistoryStatus.STARTED && request.isAbandonPrevious()) {
                open.setStatus(UpdateHistoryStatus.FAILED);
                open.setErrorMessage("interrupted — node restarted mid-update");
                open.setCompletedAt(LocalDateTime.now());
                historyRepository.save(open);

                UpdateAssignment previousAssignment = open.getUpdateAssignment();
                if (previousAssignment != null && !previousAssignment.getId().equals(assignment.getId())) {
                    updateTargetStatus(previousAssignment.getId(), device.getId(), UpdateHistoryStatus.FAILED);
                    updateAssignmentStatus(previousAssignment);
                }

                // Start a new row
                UpdateHistory newHistory = historyMapper.toEntity(request, device, assignment, firmwareImage);
                newHistory.setStartedAt(LocalDateTime.now());
                newHistory.setStatus(UpdateHistoryStatus.STARTED);
                saved = historyRepository.save(newHistory);
            } else {
                validateTransition(open.getStatus(), request.status());
                open.setStatus(request.status());
                if (request.errorMessage() != null) {
                    open.setErrorMessage(request.errorMessage());
                }
                if (isTerminal(request.status())) {
                    open.setCompletedAt(LocalDateTime.now());
                }
                saved = historyRepository.save(open);
            }
        } else {
            // No open row — must start with STARTED
            if (request.status() != UpdateHistoryStatus.STARTED) {
                throw new InvalidOperationException(
                        "Device '" + device.getName() + "' has no open update session; the first report "
                                + "must be STARTED, but received " + request.status());
            }
            UpdateHistory newHistory = historyMapper.toEntity(request, device, assignment, firmwareImage);
            newHistory.setStartedAt(LocalDateTime.now());
            newHistory.setStatus(UpdateHistoryStatus.STARTED);
            saved = historyRepository.save(newHistory);
        }

        updateTargetStatus(assignment.getId(), device.getId(), saved.getStatus());
        updateAssignmentStatus(assignment);

        if (saved.getStatus() == UpdateHistoryStatus.SUCCESS) {
            String newVersion = (request.newVersion() != null && !request.newVersion().isBlank())
                    ? request.newVersion()
                    : firmwareImage.getVersion();
            device.setCurrentFirmwareVersion(newVersion);
            device.setLastSeenAt(LocalDateTime.now());
            deviceRepository.save(device);
        }

        return historyMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public AssignmentOutcomeResponse getAssignmentOutcome(UUID assignmentId) {
        UpdateAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", assignmentId));

        List<UpdateAssignmentTarget> targets = targetRepository.findByUpdateAssignmentId(assignmentId);
        List<UpdateHistory> allHistory = historyRepository.findAllForAssignment(assignmentId);

        long expected = targets.size();
        long succeeded = 0;
        long failed = 0;
        long rolledBack = 0;
        long notReported = 0;

        List<AssignmentOutcomeResponse.DeviceOutcome> deviceOutcomes = new ArrayList<>();

        for (UpdateAssignmentTarget target : targets) {
            Device d = target.getDevice();
            UpdateHistoryStatus lastStatus = target.getLastReportedStatus();

            String statusStr = lastStatus != null ? lastStatus.name() : AssignmentOutcomeResponse.NOT_REPORTED;
            if (lastStatus == UpdateHistoryStatus.SUCCESS) succeeded++;
            else if (lastStatus == UpdateHistoryStatus.FAILED) failed++;
            else if (lastStatus == UpdateHistoryStatus.ROLLED_BACK) rolledBack++;
            else notReported++;

            Optional<UpdateHistory> latestHist = allHistory.stream()
                    .filter(h -> h.getDevice().getId().equals(d.getId()))
                    .findFirst();

            deviceOutcomes.add(AssignmentOutcomeResponse.DeviceOutcome.builder()
                    .deviceId(d.getId())
                    .deviceName(d.getName())
                    .chipTypeName(target.getChipTypeName())
                    .status(statusStr)
                    .previousVersion(latestHist.map(UpdateHistory::getPreviousVersion).orElse(null))
                    .newVersion(latestHist.map(UpdateHistory::getNewVersion).orElse(null))
                    .errorMessage(latestHist.map(UpdateHistory::getErrorMessage).orElse(null))
                    .startedAt(latestHist.map(UpdateHistory::getStartedAt).orElse(null))
                    .completedAt(latestHist.map(UpdateHistory::getCompletedAt).orElse(null))
                    .deviceArchived(d.isArchived())
                    .build());
        }

        List<String> options = new ArrayList<>();
        if (assignment.getStatus() == UpdateAssignmentStatus.PARTIALLY_COMPLETED) {
            options.add(AssignmentOutcomeResponse.OPTION_RETRY_FAILED);
            options.add(AssignmentOutcomeResponse.OPTION_LEAVE_AS_IS);
            options.add(AssignmentOutcomeResponse.OPTION_UPDATE_INDIVIDUALLY);
        }

        String targetName = assignment.getDevice() != null
                ? "Device: " + assignment.getDevice().getName()
                : assignment.getDeviceGroup() != null ? "Group: " + assignment.getDeviceGroup().getName() : "Direct";

        return AssignmentOutcomeResponse.builder()
                .assignmentId(assignment.getId())
                .assignmentStatus(assignment.getStatus().name())
                .target(targetName)
                .firmwareVersion(assignment.getFirmwareImage().getVersion())
                .chipTypeName(assignment.getFirmwareImage().getChipType().getName())
                .expectedCount(expected)
                .succeededCount(succeeded)
                .failedCount(failed)
                .rolledBackCount(rolledBack)
                .notReportedCount(notReported)
                .devices(deviceOutcomes)
                .options(options)
                .build();
    }

    @Transactional
    public AssignmentOutcomeResponse retryFailed(UUID assignmentId) {
        UpdateAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", assignmentId));

        if (assignment.getStatus() != UpdateAssignmentStatus.PARTIALLY_COMPLETED
                && assignment.getStatus() != UpdateAssignmentStatus.FAILED) {
            throw new InvalidOperationException("Only FAILED or PARTIALLY_COMPLETED assignments can be retried");
        }

        assignment.setStatus(UpdateAssignmentStatus.PENDING);
        assignmentRepository.save(assignment);
        log.info("Re-armed assignment {} to PENDING for retry", assignmentId);

        return getAssignmentOutcome(assignmentId);
    }

    @Transactional
    public AssignmentOutcomeResponse settleAssignment(UUID assignmentId, String action) {
        UpdateAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("UpdateAssignment", assignmentId));

        if (assignment.getStatus() != UpdateAssignmentStatus.PARTIALLY_COMPLETED) {
            throw new InvalidOperationException("Only PARTIALLY_COMPLETED assignments can be settled");
        }

        if (AssignmentOutcomeResponse.OPTION_LEAVE_AS_IS.equals(action)) {
            log.info("Settled assignment {} as LEAVE_AS_IS", assignmentId);
        } else if (AssignmentOutcomeResponse.OPTION_UPDATE_INDIVIDUALLY.equals(action)) {
            assignment.setStatus(UpdateAssignmentStatus.COMPLETED);
            assignmentRepository.save(assignment);
            log.info("Settled assignment {} as UPDATE_INDIVIDUALLY", assignmentId);
        } else {
            throw new InvalidOperationException("Unrecognised settlement action: " + action);
        }

        return getAssignmentOutcome(assignmentId);
    }

    // --- Helpers ---

    private void updateTargetStatus(UUID assignmentId, UUID deviceId, UpdateHistoryStatus status) {
        targetRepository.findByUpdateAssignmentIdAndDeviceId(assignmentId, deviceId)
                .ifPresent(target -> {
                    target.setLastReportedStatus(status);
                    targetRepository.save(target);
                });
    }

    private UpdateHistory createHistoryEntity(
            RecordUpdateProgressRequest request, Device device,
            UpdateAssignment assignment, FirmwareImage firmwareImage) {
        return historyMapper.toEntity(request, device, assignment, firmwareImage);
    }

    private void validateTransition(UpdateHistoryStatus current, UpdateHistoryStatus next) {
        boolean valid = switch (current) {
            case STARTED -> next == UpdateHistoryStatus.DOWNLOADING
                    || next == UpdateHistoryStatus.FAILED
                    || next == UpdateHistoryStatus.ROLLED_BACK;
            case DOWNLOADING -> next == UpdateHistoryStatus.DOWNLOADED
                    || next == UpdateHistoryStatus.FAILED
                    || next == UpdateHistoryStatus.ROLLED_BACK;
            case DOWNLOADED -> next == UpdateHistoryStatus.APPLYING
                    || next == UpdateHistoryStatus.FAILED
                    || next == UpdateHistoryStatus.ROLLED_BACK;
            case APPLYING -> next == UpdateHistoryStatus.SUCCESS
                    || next == UpdateHistoryStatus.FAILED
                    || next == UpdateHistoryStatus.ROLLED_BACK;
            default -> false;
        };

        if (!valid) {
            throw new InvalidOperationException(
                    "Invalid progress transition from " + current + " to " + next
                            + ". Expected progression is STARTED → DOWNLOADING → DOWNLOADED → APPLYING → SUCCESS/FAILED/ROLLED_BACK.");
        }
    }

    private boolean isTerminal(UpdateHistoryStatus status) {
        return status == UpdateHistoryStatus.SUCCESS
                || status == UpdateHistoryStatus.FAILED
                || status == UpdateHistoryStatus.ROLLED_BACK;
    }

    private void updateAssignmentStatus(UpdateAssignment assignment) {
        List<UpdateAssignmentTarget> targets = targetRepository.findByUpdateAssignmentId(assignment.getId());
        if (targets.isEmpty()) {
            return;
        }

        long total = targets.size();
        long success = 0;
        long failed = 0;
        long rolledBack = 0;
        long inProgressOrStarted = 0;

        for (UpdateAssignmentTarget t : targets) {
            UpdateHistoryStatus s = t.getLastReportedStatus();
            if (s == UpdateHistoryStatus.SUCCESS) success++;
            else if (s == UpdateHistoryStatus.FAILED) failed++;
            else if (s == UpdateHistoryStatus.ROLLED_BACK) rolledBack++;
            else if (s != null) inProgressOrStarted++;
        }

        UpdateAssignmentStatus oldStatus = assignment.getStatus();
        UpdateAssignmentStatus newStatus;

        if (success == total) {
            newStatus = UpdateAssignmentStatus.COMPLETED;
        } else if (rolledBack == total) {
            newStatus = UpdateAssignmentStatus.ROLLED_BACK;
        } else if (failed == total) {
            newStatus = UpdateAssignmentStatus.FAILED;
        } else if (success > 0 && (failed > 0 || success < total)) {
            long terminalCount = success + failed + rolledBack;
            if (terminalCount == total) {
                newStatus = UpdateAssignmentStatus.PARTIALLY_COMPLETED;
            } else if (success > 0 || inProgressOrStarted > 0) {
                newStatus = UpdateAssignmentStatus.IN_PROGRESS;
            } else {
                newStatus = UpdateAssignmentStatus.PENDING;
            }
        } else if (failed > 0 || rolledBack > 0) {
            long terminalCount = success + failed + rolledBack;
            if (terminalCount == total) {
                newStatus = UpdateAssignmentStatus.FAILED;
            } else {
                newStatus = UpdateAssignmentStatus.IN_PROGRESS;
            }
        } else if (success > 0 || inProgressOrStarted > 0) {
            newStatus = UpdateAssignmentStatus.IN_PROGRESS;
        } else {
            newStatus = UpdateAssignmentStatus.PENDING;
        }

        if (oldStatus != newStatus) {
            assignment.setStatus(newStatus);
            assignmentRepository.save(assignment);
            log.info("Assignment {} status updated from {} to {}", assignment.getId(), oldStatus, newStatus);
        }
    }
}