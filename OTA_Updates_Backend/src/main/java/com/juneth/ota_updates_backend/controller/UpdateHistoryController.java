package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.juneth.ota_updates_backend.dto.response.AssignmentOutcomeResponse;
import com.juneth.ota_updates_backend.dto.response.UpdateHistoryResponse;
import com.juneth.ota_updates_backend.service.UpdateHistoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/update-history")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Update History", description = "Audit logs, rollout outcomes, retries, and settlement")
@SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
public class UpdateHistoryController {

    private final UpdateHistoryService updateHistoryService;

    @GetMapping
    public ResponseEntity<List<UpdateHistoryResponse>> getAllHistory() {
        return ResponseEntity.ok(updateHistoryService.getAllHistory());
    }

    @GetMapping("/{id}")
    public ResponseEntity<UpdateHistoryResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(updateHistoryService.getById(id));
    }

    @GetMapping("/device/{deviceId}")
    public ResponseEntity<List<UpdateHistoryResponse>> getByDevice(@PathVariable UUID deviceId) {
        return ResponseEntity.ok(updateHistoryService.getByDevice(deviceId));
    }

    @GetMapping("/assignment/{assignmentId}")
    public ResponseEntity<List<UpdateHistoryResponse>> getByAssignment(@PathVariable UUID assignmentId) {
        return ResponseEntity.ok(updateHistoryService.getByAssignment(assignmentId));
    }

    @GetMapping("/assignment/{assignmentId}/outcome")
    public ResponseEntity<AssignmentOutcomeResponse> getAssignmentOutcome(@PathVariable UUID assignmentId) {
        return ResponseEntity.ok(updateHistoryService.getAssignmentOutcome(assignmentId));
    }

    @PostMapping("/assignment/{assignmentId}/retry")
    public ResponseEntity<AssignmentOutcomeResponse> retryFailed(@PathVariable UUID assignmentId) {
        return ResponseEntity.ok(updateHistoryService.retryFailed(assignmentId));
    }

    @PostMapping("/assignment/{assignmentId}/settle")
    public ResponseEntity<AssignmentOutcomeResponse> settleAssignment(
            @PathVariable UUID assignmentId,
            @RequestParam(defaultValue = "LEAVE_AS_IS") String action) {
        return ResponseEntity.ok(updateHistoryService.settleAssignment(assignmentId, action));
    }
}
