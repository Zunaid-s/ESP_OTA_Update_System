package com.juneth.ota_updates_backend.repository;

import com.juneth.ota_updates_backend.entity.UpdateAssignmentTarget;
import com.juneth.ota_updates_backend.enums.UpdateHistoryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UpdateAssignmentTargetRepository extends JpaRepository<UpdateAssignmentTarget, UUID> {

    List<UpdateAssignmentTarget> findByUpdateAssignmentId(UUID assignmentId);

    Optional<UpdateAssignmentTarget> findByUpdateAssignmentIdAndDeviceId(UUID assignmentId, UUID deviceId);

    long countByUpdateAssignmentId(UUID assignmentId);

    long countByUpdateAssignmentIdAndLastReportedStatus(UUID assignmentId, UpdateHistoryStatus status);

    /**
     * Targets whose device has been archived. Kept visible so a rollout's outcome still names
     * every node it expected, even after the node is retired.
     */
    @Query("""
        SELECT t FROM UpdateAssignmentTarget t
        WHERE t.updateAssignment.id = :assignmentId
          AND t.device.archived = true
    """)
    List<UpdateAssignmentTarget> findArchivedTargets(@Param("assignmentId") UUID assignmentId);

    void deleteByUpdateAssignmentId(UUID assignmentId);

    void deleteByDeviceId(UUID deviceId);
}
