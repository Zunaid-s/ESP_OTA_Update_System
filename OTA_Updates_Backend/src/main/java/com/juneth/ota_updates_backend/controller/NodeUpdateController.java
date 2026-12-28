package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.config.OpenApiConfig;
import com.juneth.ota_updates_backend.dto.request.RecordUpdateProgressRequest;
import com.juneth.ota_updates_backend.dto.response.CheckForUpdateResponse;
import com.juneth.ota_updates_backend.dto.response.UpdateHistoryResponse;
import com.juneth.ota_updates_backend.entity.Device;
import com.juneth.ota_updates_backend.service.FirmwareService;
import com.juneth.ota_updates_backend.service.UpdateAssignmentService;
import com.juneth.ota_updates_backend.service.UpdateHistoryService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/nodes")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Nodes", description = "ESP32 node endpoints authenticated via X-Device-Api-Key")
@SecurityRequirement(name = OpenApiConfig.SCHEME_DEVICE_API_KEY)
public class NodeUpdateController {

    private final UpdateHistoryService updateHistoryService;
    private final UpdateAssignmentService updateAssignmentService;
    private final FirmwareService firmwareService;

    /**
     * Streams a signed firmware binary to an authenticated node that has an active
     * ({@code PENDING} or {@code IN_PROGRESS}) assignment for that firmware.
     */
    @GetMapping("/firmware/{firmwareId}/download")
    public ResponseEntity<Resource> downloadFirmware(
            @PathVariable UUID firmwareId,
            @RequestHeader(value = "X-Device-Api-Key", required = false) String apiKey) {

        Device device = updateHistoryService.resolveDevice(apiKey);
        if (device == null) {
            log.warn("Firmware download rejected: unrecognised device API key");
            return ResponseEntity.status(401).build();
        }

        FirmwareService.FirmwareDownload download = firmwareService.loadFirmwareForDevice(firmwareId, device);
        String fileName = download.firmware().getFileName() != null
                ? download.firmware().getFileName()
                : firmwareId + ".bin";

        ContentDisposition contentDisposition = ContentDisposition.attachment()
                .filename(fileName)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(download.contentLength())
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition.toString())
                .header("X-Firmware-Version", download.firmware().getVersion())
                .header("X-Firmware-Checksum", download.firmware().getChecksum())
                .header("X-Firmware-Signature", download.firmware().getSignature())
                .body(download.resource());
    }

    /**
     * Checks whether the authenticated node has a pending firmware update matching its board.
     *
     * <p>Returns {@code 200 OK} with {@code {"updateAvailable": false}} when no update is queued.</p>
     */
    @GetMapping("/check-for-update")
    public ResponseEntity<CheckForUpdateResponse> checkForUpdate(
            @RequestHeader(value = "X-Device-Api-Key", required = false) String apiKey) {

        Device device = updateHistoryService.resolveDevice(apiKey);
        if (device == null) {
            log.warn("Check-for-update rejected: unrecognised device API key");
            return ResponseEntity.status(401).build();
        }

        return ResponseEntity.ok(updateAssignmentService.checkForUpdate(device));
    }

    /**
     * Records one step of an update, reported by the node itself.
     *
     * <p>The device is resolved from the API key header and never taken from the request body.
     * {@code SecurityConfig} still permits all of {@code /api/**} until Stage 26, so accepting a
     * device identifier in the payload would let anyone write history for a node they cannot
     * authenticate as. An unrecognised key returns 401.</p>
     *
     * <p>Steps must advance in order — STARTED, DOWNLOADING, DOWNLOADED, APPLYING, then a
     * terminal SUCCESS, FAILED or ROLLED_BACK. A report that moves backwards or skips a step
     * returns 400 naming the device's current status so the firmware can resynchronise.</p>
     */
    @PostMapping("/update-progress")
    public ResponseEntity<UpdateHistoryResponse> recordProgress(
            @Valid @RequestBody RecordUpdateProgressRequest request,
            @RequestHeader(value = "X-Device-Api-Key", required = false) String apiKey) {

        Device device = updateHistoryService.resolveDevice(apiKey);
        if (device == null) {
            log.warn("Update progress report rejected: unrecognised device API key");
            return ResponseEntity.status(401).build();
        }

        return ResponseEntity.ok(updateHistoryService.recordProgress(request, device));
    }
}
