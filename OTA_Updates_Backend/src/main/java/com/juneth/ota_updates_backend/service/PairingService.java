package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.dto.request.ClaimPairingRequest;
import com.juneth.ota_updates_backend.dto.request.InitiatePairingRequest;
import com.juneth.ota_updates_backend.dto.response.ClaimPairingResponse;
import com.juneth.ota_updates_backend.dto.response.LiveStatusEvent;
import com.juneth.ota_updates_backend.dto.response.PairingSessionResponse;
import com.juneth.ota_updates_backend.entity.ChipType;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.entity.DeviceGroup;
import com.juneth.ota_updates_backend.entity.PairingSession;
import com.juneth.ota_updates_backend.enums.DeviceStatus;
import com.juneth.ota_updates_backend.enums.PairingStatus;
import com.juneth.ota_updates_backend.exception.DuplicateResourceException;
import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import com.juneth.ota_updates_backend.repository.ChipTypeRepository;
import com.juneth.ota_updates_backend.repository.DeviceGroupRepository;
import com.juneth.ota_updates_backend.repository.DeviceRepository;
import com.juneth.ota_updates_backend.repository.PairingSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class PairingService {

    private static final String TEMP_ID_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int TEMP_ID_LENGTH = 8;
    private static final int DEFAULT_TTL_MINUTES = 10;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final PairingSessionRepository pairingSessionRepository;
    private final ChipTypeRepository chipTypeRepository;
    private final DeviceGroupRepository deviceGroupRepository;
    private final DeviceRepository deviceRepository;
    private final LiveStatusPublisher liveStatusPublisher;

    @Value("${app.pairing.advertised-mqtt-host:}")
    private String advertisedMqttHost;

    @Value("${app.mqtt.broker-host:localhost}")
    private String mqttBrokerHost;

    @Value("${app.mqtt.broker-port:1883}")
    private int mqttBrokerPort;

    @Transactional
    public PairingSessionResponse initiatePairing(InitiatePairingRequest request) {
        ChipType chipType = chipTypeRepository.findById(request.chipTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("ChipType", request.chipTypeId()));

        Set<UUID> groupIds = new HashSet<>();
        if (request.groupIds() != null && !request.groupIds().isEmpty()) {
            for (UUID groupId : request.groupIds()) {
                DeviceGroup group = deviceGroupRepository.findById(groupId)
                        .orElseThrow(() -> new ResourceNotFoundException("DeviceGroup", groupId));
                if (group.isArchived()) {
                    throw new InvalidOperationException(
                            "DeviceGroup '" + group.getName() + "' is archived and cannot be used for pairing.");
                }
                groupIds.add(group.getId());
            }
        }

        int ttl = request.ttlMinutes() != null ? request.ttlMinutes() : DEFAULT_TTL_MINUTES;
        String tempId = generateUniqueTempId();

        PairingSession session = PairingSession.builder()
                .tempId(tempId)
                .deviceName(request.name().trim())
                .chipType(chipType)
                .groupIds(groupIds)
                .status(PairingStatus.PENDING)
                .expiresAt(LocalDateTime.now().plusMinutes(ttl))
                .build();

        PairingSession saved = pairingSessionRepository.save(session);
        log.info("Initiated pairing session tempId='{}' for device '{}' (chipType='{}', ttl={}m)",
                saved.getTempId(), saved.getDeviceName(), chipType.getName(), ttl);
        return toResponse(saved);
    }

    @Transactional(noRollbackFor = InvalidOperationException.class)
    public ClaimPairingResponse claimPairing(ClaimPairingRequest request) {
        String normalizedTempId = request.tempId().toUpperCase();
        PairingSession session = pairingSessionRepository.findByTempId(normalizedTempId)
                .orElseThrow(() -> new ResourceNotFoundException("PairingSession with tempId: " + normalizedTempId));

        LocalDateTime now = LocalDateTime.now();
        if (session.getStatus() == PairingStatus.PENDING && session.getExpiresAt().isBefore(now)) {
            session.setStatus(PairingStatus.EXPIRED);
            pairingSessionRepository.save(session);
            throw new InvalidOperationException("Pairing session '" + normalizedTempId + "' has expired.");
        }

        if (session.getStatus() != PairingStatus.PENDING) {
            throw new InvalidOperationException(
                    "Pairing session '" + normalizedTempId + "' cannot be claimed (status: " + session.getStatus() + ").");
        }

        String normalizedMac = request.macAddress().toUpperCase();
        if (deviceRepository.existsByMacAddress(normalizedMac)) {
            throw new DuplicateResourceException("Device", "macAddress", normalizedMac);
        }

        ChipType chipType = session.getChipType();
        Set<DeviceGroup> groups = new HashSet<>();

        // Auto-enroll into matching board group (same name as ChipType) if present and not archived
        deviceGroupRepository.findByName(chipType.getName())
                .filter(g -> !g.isArchived())
                .ifPresent(groups::add);

        // Enroll into any explicitly configured groups
        for (UUID groupId : session.getGroupIds()) {
            deviceGroupRepository.findById(groupId)
                    .filter(g -> !g.isArchived())
                    .ifPresent(groups::add);
        }

        String apiKey = generateUniqueApiKey();
        Device device = Device.builder()
                .name(session.getDeviceName())
                .chipType(chipType)
                .macAddress(normalizedMac)
                .apiKey(apiKey)
                .currentFirmwareVersion(
                        request.currentFirmwareVersion() != null && !request.currentFirmwareVersion().isBlank()
                                ? request.currentFirmwareVersion().trim()
                                : null)
                .status(DeviceStatus.PAIRED)
                .lastSeenAt(now)
                .deviceGroups(groups)
                .build();

        Device savedDevice = deviceRepository.save(device);

        session.setStatus(PairingStatus.CLAIMED);
        session.setDevice(savedDevice);
        session.setClaimedMacAddress(normalizedMac);
        session.setClaimedAt(now);
        pairingSessionRepository.save(session);

        String brokerHost = (advertisedMqttHost != null && !advertisedMqttHost.isBlank())
                ? advertisedMqttHost
                : mqttBrokerHost;

        log.info("Pairing session '{}' claimed by MAC {} -> created device ID {}",
                normalizedTempId, normalizedMac, savedDevice.getId());

        liveStatusPublisher.publishAfterCommit(LiveStatusEvent.builder()
                .eventType(LiveStatusEvent.EventType.PAIRING_STATUS)
                .tempId(normalizedTempId)
                .deviceId(savedDevice.getId())
                .deviceName(savedDevice.getName())
                .status(PairingStatus.CLAIMED.name())
                .timestamp(now)
                .build());

        Set<String> groupNames = groups.stream()
                .map(DeviceGroup::getName)
                .collect(Collectors.toSet());

        return ClaimPairingResponse.builder()
                .deviceId(savedDevice.getId())
                .apiKey(savedDevice.getApiKey())
                .deviceName(savedDevice.getName())
                .chipTypeName(chipType.getName())
                .groupNames(groupNames)
                .mqttBrokerHost(brokerHost)
                .mqttBrokerPort(mqttBrokerPort)
                .build();
    }

    @Transactional(readOnly = true)
    public List<PairingSessionResponse> getAllSessions() {
        return pairingSessionRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public PairingSessionResponse getByTempId(String tempId) {
        String normalizedTempId = tempId.toUpperCase();
        PairingSession session = pairingSessionRepository.findByTempId(normalizedTempId)
                .orElseThrow(() -> new ResourceNotFoundException("PairingSession with tempId: " + normalizedTempId));
        return toResponse(session);
    }

    @Transactional
    public PairingSessionResponse cancelPairing(String tempId) {
        String normalizedTempId = tempId.toUpperCase();
        PairingSession session = pairingSessionRepository.findByTempId(normalizedTempId)
                .orElseThrow(() -> new ResourceNotFoundException("PairingSession with tempId: " + normalizedTempId));

        if (session.getStatus() != PairingStatus.PENDING) {
            throw new InvalidOperationException(
                    "Only PENDING pairing sessions can be cancelled (current status: " + session.getStatus() + ").");
        }

        session.setStatus(PairingStatus.CANCELLED);
        PairingSession saved = pairingSessionRepository.save(session);
        log.info("Cancelled pairing session '{}'", normalizedTempId);
        return toResponse(saved);
    }

    private String generateUniqueTempId() {
        String candidate;
        do {
            StringBuilder sb = new StringBuilder(TEMP_ID_LENGTH);
            for (int i = 0; i < TEMP_ID_LENGTH; i++) {
                sb.append(TEMP_ID_CHARS.charAt(SECURE_RANDOM.nextInt(TEMP_ID_CHARS.length())));
            }
            candidate = sb.toString();
        } while (pairingSessionRepository.existsByTempId(candidate));
        return candidate;
    }

    private String generateUniqueApiKey() {
        String apiKey = UUID.randomUUID().toString();
        while (deviceRepository.existsByApiKey(apiKey)) {
            apiKey = UUID.randomUUID().toString();
        }
        return apiKey;
    }

    private PairingSessionResponse toResponse(PairingSession session) {
        PairingStatus effectiveStatus = session.getStatus();
        if (effectiveStatus == PairingStatus.PENDING && session.getExpiresAt().isBefore(LocalDateTime.now())) {
            effectiveStatus = PairingStatus.EXPIRED;
        }

        return PairingSessionResponse.builder()
                .id(session.getId())
                .tempId(session.getTempId())
                .deviceName(session.getDeviceName())
                .chipTypeId(session.getChipType().getId())
                .chipTypeName(session.getChipType().getName())
                .groupIds(new HashSet<>(session.getGroupIds()))
                .status(effectiveStatus)
                .deviceId(session.getDevice() != null ? session.getDevice().getId() : null)
                .claimedMacAddress(session.getClaimedMacAddress())
                .expiresAt(session.getExpiresAt())
                .claimedAt(session.getClaimedAt())
                .createdAt(session.getCreatedAt())
                .build();
    }
}
