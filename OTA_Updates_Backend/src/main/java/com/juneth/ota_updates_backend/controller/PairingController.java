package com.juneth.ota_updates_backend.controller;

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
public class PairingController {

    private final PairingService pairingService;

    @PostMapping("/initiate")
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
    public ResponseEntity<List<PairingSessionResponse>> getAllSessions() {
        return ResponseEntity.ok(pairingService.getAllSessions());
    }

    @GetMapping("/{tempId}")
    public ResponseEntity<PairingSessionResponse> getByTempId(@PathVariable String tempId) {
        return ResponseEntity.ok(pairingService.getByTempId(tempId));
    }

    @DeleteMapping("/{tempId}")
    public ResponseEntity<PairingSessionResponse> cancelPairing(@PathVariable String tempId) {
        return ResponseEntity.ok(pairingService.cancelPairing(tempId));
    }
}
