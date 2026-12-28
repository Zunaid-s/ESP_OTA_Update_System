package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.juneth.ota_updates_backend.dto.request.CreateUpdateAssignmentRequest;
import com.juneth.ota_updates_backend.dto.response.UpdateAssignmentResponse;
import com.juneth.ota_updates_backend.service.UpdateAssignmentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/update-assignments")
@RequiredArgsConstructor
@Tag(name = "Update Assignments", description = "Schedule, inspect, and cancel device or group OTA rollouts")
@SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
public class UpdateAssignmentController {

    private final UpdateAssignmentService updateAssignmentService;

    @PostMapping
    public ResponseEntity<UpdateAssignmentResponse> createAssignment(
            @Valid @RequestBody CreateUpdateAssignmentRequest request) {
        UpdateAssignmentResponse response = updateAssignmentService.createAssignment(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<UpdateAssignmentResponse>> getAllAssignments() {
        return ResponseEntity.ok(updateAssignmentService.getAllAssignments());
    }

    @GetMapping("/{id}")
    public ResponseEntity<UpdateAssignmentResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(updateAssignmentService.getById(id));
    }

    @GetMapping("/by-group/{groupId}")
    public ResponseEntity<List<UpdateAssignmentResponse>> getByGroup(@PathVariable UUID groupId) {
        return ResponseEntity.ok(updateAssignmentService.getByGroup(groupId));
    }

    @GetMapping("/by-device/{deviceId}")
    public ResponseEntity<List<UpdateAssignmentResponse>> getByDevice(@PathVariable UUID deviceId) {
        return ResponseEntity.ok(updateAssignmentService.getByDevice(deviceId));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<UpdateAssignmentResponse> cancelAssignment(@PathVariable UUID id) {
        return ResponseEntity.ok(updateAssignmentService.cancelAssignment(id));
    }
}
