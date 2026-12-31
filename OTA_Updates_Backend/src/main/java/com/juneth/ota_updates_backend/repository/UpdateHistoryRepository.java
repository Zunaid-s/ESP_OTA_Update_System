package com.juneth.ota_updates_backend.repository;

import com.juneth.ota_updates_backend.entity.UpdateHistory;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UpdateHistoryRepository extends JpaRepository<UpdateHistory, UUID> {

    List<UpdateHistory> findAllByOrderByCreatedAtDesc();

    List<UpdateHistory> findByDeviceIdOrderByCreatedAtDesc(UUID deviceId);

    List<UpdateHistory> findByUpdateAssignmentIdOrderByCreatedAtDesc(UUID assignmentId);

    List<UpdateHistory> findByDeviceIdAndStatus(UUID deviceId, UpdateHistoryStatus status);

    Optional<UpdateHistory> findFirstByDeviceIdOrderByCreatedAtDesc(UUID deviceId);

    boolean existsByFirmwareImageId(UUID firmwareImageId);

    boolean existsByDeviceId(UUID deviceId);

    long countByFirmwareImageId(UUID firmwareImageId);

    long countByUpdateAssignmentId(UUID assignmentId);

    @Query("SELECT h FROM UpdateHistory h WHERE h.updateAssignment.id = :assignmentId ORDER BY h.createdAt DESC")
    List<UpdateHistory> findAllForAssignment(@Param("assignmentId") UUID assignmentId);

    @Query("SELECT h FROM UpdateHistory h WHERE h.updateAssignment.id = :assignmentId AND h.device.id = :deviceId ORDER BY h.createdAt DESC")
    List<UpdateHistory> findForAssignmentAndDevice(
            @Param("assignmentId") UUID assignmentId,
            @Param("deviceId") UUID deviceId);

}