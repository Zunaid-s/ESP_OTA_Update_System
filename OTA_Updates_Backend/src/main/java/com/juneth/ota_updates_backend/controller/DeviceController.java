package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.juneth.ota_updates_backend.dto.request.CreateDeviceRequest;
import com.juneth.ota_updates_backend.dto.request.UpdateDeviceRequest;
import com.juneth.ota_updates_backend.dto.response.DeviceResponse;
import com.juneth.ota_updates_backend.service.DeviceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
@Tag(name = "Devices", description = "Registered ESP32 devices, API keys, and group memberships")
@SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
public class DeviceController {

    private final DeviceService deviceService;

    @PostMapping
    public ResponseEntity<DeviceResponse> createDevice(@Valid @RequestBody CreateDeviceRequest request) {
        DeviceResponse response = deviceService.createDevice(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<DeviceResponse>> getAllDevices() {
        return ResponseEntity.ok(deviceService.getAllDevices());
    }

    @GetMapping("/{id}")
    public ResponseEntity<DeviceResponse> getDeviceById(@PathVariable UUID id) {
        return ResponseEntity.ok(deviceService.getDeviceById(id));
    }

    @GetMapping("/by-mac/{macAddress}")
    public ResponseEntity<DeviceResponse> getDeviceByMacAddress(@PathVariable String macAddress) {
        return ResponseEntity.ok(deviceService.getDeviceByMacAddress(macAddress));
    }

    @GetMapping("/by-api-key/{apiKey}")
    public ResponseEntity<DeviceResponse> getDeviceByApiKey(@PathVariable String apiKey) {
        return ResponseEntity.ok(deviceService.getDeviceByApiKey(apiKey));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DeviceResponse> updateDevice(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateDeviceRequest request) {
        return ResponseEntity.ok(deviceService.updateDevice(id, request));
    }

    @PostMapping("/{deviceId}/groups/{groupId}")
    public ResponseEntity<DeviceResponse> addToGroup(
            @PathVariable UUID deviceId,
            @PathVariable UUID groupId) {
        return ResponseEntity.ok(deviceService.addToGroup(deviceId, groupId));
    }

    @DeleteMapping("/{deviceId}/groups/{groupId}")
    public ResponseEntity<DeviceResponse> removeFromGroup(
            @PathVariable UUID deviceId,
            @PathVariable UUID groupId) {
        return ResponseEntity.ok(deviceService.removeFromGroup(deviceId, groupId));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDevice(@PathVariable UUID id) {
        deviceService.deleteDevice(id);
        return ResponseEntity.noContent().build();
    }
}
