package com.juneth.ota_updates_backend.repository;

import com.juneth.ota_updates_backend.entity.UpdateAssignment;
import com.juneth.ota_updates_backend.enums.UpdateAssignmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UpdateAssignmentRepository extends JpaRepository<UpdateAssignment, UUID> {
    List<UpdateAssignment> findByDeviceId(UUID deviceId);

    List<UpdateAssignment> findByDeviceGroupId(UUID groupId);

    List<UpdateAssignment> findByDeviceIdAndStatus(UUID deviceId, UpdateAssignmentStatus status);

    List<UpdateAssignment> findByDeviceGroupIdAndStatus(UUID groupId, UpdateAssignmentStatus status);

    List<UpdateAssignment> findByFirmwareImageId(UUID firmwareImageId);

    boolean existsByFirmwareImageId(UUID firmwareImageId);

    boolean existsByFirmwareImageIdAndStatus(UUID firmwareImageId, UpdateAssignmentStatus status);

    List<UpdateAssignment> findByDeviceGroupIdOrderByCreatedAtDesc(UUID groupId);

    /**
     * Active assignments already queued against one group for one board.
     *
     * <p>This is the "one rollout per (group, chip type)" rule: a group may hold a
     * NodeMCU-32S rollout and an ESP32-C3 rollout at the same time, but never two
     * competing rollouts for the same board.</p>
     */
    @Query("""
        SELECT ua FROM UpdateAssignment ua
        WHERE ua.deviceGroup.id = :groupId
          AND ua.firmwareImage.chipType.id = :chipTypeId
          AND ua.status IN :statuses
        ORDER BY ua.createdAt DESC
    """)
    List<UpdateAssignment> findGroupAssignmentsForChipType(
            @Param("groupId") UUID groupId,
            @Param("chipTypeId") UUID chipTypeId,
            @Param("statuses") Collection<UpdateAssignmentStatus> statuses
    );

    /**
     * Active assignments that would compete for the given devices for one board, whether
     * they were assigned directly or reach the devices through a group they belong to.
     */
    @Query("""
        SELECT DISTINCT ua FROM UpdateAssignment ua
        LEFT JOIN ua.device d
        LEFT JOIN ua.deviceGroup dg
        LEFT JOIN dg.devices dgm
        WHERE (d.id IN :deviceIds OR dgm.id IN :deviceIds)
          AND ua.firmwareImage.chipType.id = :chipTypeId
          AND ua.status IN :statuses
        ORDER BY ua.createdAt DESC
    """)
    List<UpdateAssignment> findCompetingAssignments(
            @Param("deviceIds") Collection<UUID> deviceIds,
            @Param("chipTypeId") UUID chipTypeId,
            @Param("statuses") Collection<UpdateAssignmentStatus> statuses
    );

    /**
     * Every assignment that reaches a device directly or through any of its groups,
     * in newest-first order.
     */
    @Query("""
        SELECT DISTINCT ua FROM UpdateAssignment ua
        LEFT JOIN ua.device d
        LEFT JOIN ua.deviceGroup dg
        LEFT JOIN dg.devices dgm
        WHERE d.id = :deviceId OR dgm.id = :deviceId
        ORDER BY ua.createdAt DESC
    """)
    List<UpdateAssignment> findAllAssignmentsForDevice(@Param("deviceId") UUID deviceId);

    Optional<UpdateAssignment> findFirstByDeviceIdAndStatusOrderByCreatedAtDesc(UUID deviceId, UpdateAssignmentStatus status);

    Optional<UpdateAssignment> findFirstByDeviceGroupIdAndStatusOrderByCreatedAtDesc(UUID groupId, UpdateAssignmentStatus status);

    @Query("""
        SELECT DISTINCT ua FROM UpdateAssignment ua
        LEFT JOIN ua.device d
        LEFT JOIN ua.deviceGroup dg
        LEFT JOIN dg.devices dgm
        WHERE ua.firmwareImage.chipType.id = :chipTypeId
          AND ua.firmwareImage.archived = false
          AND ua.status = :status
          AND (
              EXISTS (
                  SELECT 1 FROM UpdateAssignmentTarget t
                  WHERE t.updateAssignment = ua
                    AND t.device.id = :deviceId
                    AND (t.lastReportedStatus IS NULL
                         OR t.lastReportedStatus <> com.juneth.ota_updates_backend.enums.UpdateHistoryStatus.SUCCESS)
              )
              OR (
                  NOT EXISTS (
                      SELECT 1 FROM UpdateAssignmentTarget tAll
                      WHERE tAll.updateAssignment = ua
                  )
                  AND (d.id = :deviceId OR dgm.id = :deviceId)
              )
          )
        ORDER BY ua.createdAt DESC
    """)
    List<UpdateAssignment> findPendingAssignmentsForDeviceAndChipType(
            @Param("deviceId") UUID deviceId,
            @Param("chipTypeId") UUID chipTypeId,
            @Param("status") UpdateAssignmentStatus status
    );

    @Query("""
        SELECT COUNT(DISTINCT ua) > 0 FROM UpdateAssignment ua
        LEFT JOIN ua.device d
        LEFT JOIN ua.deviceGroup dg
        LEFT JOIN dg.devices dgm
        WHERE ua.firmwareImage.id = :firmwareImageId
          AND ua.firmwareImage.archived = false
          AND ua.status IN :statuses
          AND (
              EXISTS (
                  SELECT 1 FROM UpdateAssignmentTarget t
                  WHERE t.updateAssignment = ua
                    AND t.device.id = :deviceId
                    AND (t.lastReportedStatus IS NULL
                         OR t.lastReportedStatus <> com.juneth.ota_updates_backend.enums.UpdateHistoryStatus.SUCCESS)
              )
              OR (
                  NOT EXISTS (
                      SELECT 1 FROM UpdateAssignmentTarget tAll
                      WHERE tAll.updateAssignment = ua
                  )
                  AND (d.id = :deviceId OR dgm.id = :deviceId)
              )
          )
    """)
    boolean existsActiveAssignmentForDeviceAndFirmware(
            @Param("deviceId") UUID deviceId,
            @Param("firmwareImageId") UUID firmwareImageId,
            @Param("statuses") Collection<UpdateAssignmentStatus> statuses
    );

    @Query("""
        SELECT ua FROM UpdateAssignment ua
        LEFT JOIN ua.device d
        LEFT JOIN ua.deviceGroup dg
        LEFT JOIN dg.devices dgm
        WHERE (d.id = :deviceId OR dgm.id = :deviceId)
          AND ua.status = :status
        ORDER BY ua.createdAt DESC
    """)
    List<UpdateAssignment> findActiveAssignmentsForDevice(
            @Param("deviceId") UUID deviceId,
            @Param("status") UpdateAssignmentStatus status
    );
}
