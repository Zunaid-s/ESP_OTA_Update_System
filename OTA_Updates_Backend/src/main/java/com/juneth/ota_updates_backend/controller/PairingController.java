package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.juneth.ota_updates_backend.dto.request.ClaimPairingRequest;
import com.juneth.ota_updates_backend.dto.request.InitiatePairingRequest;
import com.juneth.ota_updates_backend.dto.response.ClaimPairingResponse;
import com.juneth.ota_updates_backend.dto.response.PairingSessionResponse;
import com.juneth.ota_updates_backend.service.PairingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/pairing")
@RequiredArgsConstructor
@Tag(name = "Pairing", description = "Short-lived 8-char alphanumeric pairing sessions (POST /claim is public)")
public class PairingController {

    private final PairingService pairingService;

    @PostMapping("/initiate")
    @SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
    public ResponseEntity<PairingSessionResponse> initiatePairing(
            @Valid @RequestBody InitiatePairingRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(pairingService.initiatePairing(request));
    }

    @PostMapping("/claim")
    public ResponseEntity<ClaimPairingResponse> claimPairing(
            @Valid @RequestBody ClaimPairingRequest request) {
        return ResponseEntity.ok(pairingService.claimPairing(request));
    }

    @GetMapping
    @SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
    public ResponseEntity<List<PairingSessionResponse>> getAllSessions() {
        return ResponseEntity.ok(pairingService.getAllSessions());
    }

    @GetMapping("/{tempId}")
    @SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
    public ResponseEntity<PairingSessionResponse> getByTempId(@PathVariable String tempId) {
        return ResponseEntity.ok(pairingService.getByTempId(tempId));
    }

    @DeleteMapping("/{tempId}")
    @SecurityRequirement(name = OpenApiConfig.SCHEME_SESSION)
    public ResponseEntity<PairingSessionResponse> cancelPairing(@PathVariable String tempId) {
        return ResponseEntity.ok(pairingService.cancelPairing(tempId));
    }
}
