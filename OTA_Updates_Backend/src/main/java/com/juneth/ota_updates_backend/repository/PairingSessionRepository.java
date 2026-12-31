package com.juneth.ota_updates_backend.repository;

import com.juneth.ota_updates_backend.entity.PairingSession;
import com.juneth.ota_updates_backend.enums.PairingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PairingSessionRepository extends JpaRepository<PairingSession, UUID> {
    Optional<PairingSession> findByTempId(String tempId);

    boolean existsByTempId(String tempId);

    List<PairingSession> findAllByOrderByCreatedAtDesc();

    List<PairingSession> findByStatus(PairingStatus status);

    List<PairingSession> findByDeviceId(UUID deviceId);
}
