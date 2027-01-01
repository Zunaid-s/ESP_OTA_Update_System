# OTA Updates Backend — Codebase Architecture & Class Explainer

This document provides a comprehensive guide to every package and Java class in the `OTA_Updates_Backend` service (`com.juneth.ota_updates_backend`).

---

## Table of Contents
1. [Root Application](#1-root-application)
2. [Domain Entities (`entity`)](#2-domain-entities-entity)
3. [Domain Enums (`enums`)](#3-domain-enums-enums)
4. [Data Access Layer (`repository`)](#4-data-access-layer-repository)
5. [Request DTOs (`dto.request`)](#5-request-dtos-dtorequest)
6. [Response DTOs (`dto.response`)](#6-response-dtos-dtoresponse)
7. [Mapping Components (`mapper`)](#7-mapping-components-mapper)
8. [Data Seeding (`seeder`)](#8-data-seeding-seeder)
9. [Exception Handling (`exception`)](#9-exception-handling-exception)
10. [Application Configuration (`config`)](#10-application-configuration-config)
11. [Service Layer (`service`)](#11-service-layer-service)
12. [REST Controllers (`controller`)](#12-rest-controllers-controller)

---

## 1. Root Application

**Package:** `com.juneth.ota_updates_backend`

### `OtaUpdatesBackendApplication.java`
- **Purpose:** Entry point for the Spring Boot application.
- **Key Responsibilities:**
  - Bootstraps the Spring ApplicationContext via `@SpringBootApplication`.
  - Enables auto-configuration for Spring MVC, Spring Data JPA, Flyway database migrations, WebSocket, and MQTT integration.
  - Hosts the standard `main(String[] args)` method.

---

## 2. Domain Entities (`entity`)

**Package:** `com.juneth.ota_updates_backend.entity`  
These classes represent PostgreSQL relational database tables mapped through Jakarta Persistence API (JPA) with Hibernate.

```
┌──────────────┐          ┌───────────────────────────┐          ┌───────────────┐
│   ChipType   │ 1 ──── * │          Device           │ * ──── * │  DeviceGroup  │
└──────────────┘          └───────────────────────────┘          └───────────────┘
       │ 1                              │ 1                              │ 1
       │                                │                                │
       ▼ *                              ▼ *                              ▼ *
┌──────────────┐          ┌───────────────────────────┐                  │
│FirmwareImage │ 1 ──── * │     UpdateAssignment      │ * ───────────────┘
└──────────────┘          └───────────────────────────┘
       │ 1                   │ 1                 │ 1
       │                     │                   ▼ *
       │                     │         ┌────────────────────────┐
       │                     │         │ UpdateAssignmentTarget │ (frozen snapshot)
       │                     │         └────────────────────────┘
       ▼ *                   ▼ *
┌─────────────────────────────────────────────────────┐
│                    UpdateHistory                    │
└─────────────────────────────────────────────────────┘
```

### `ChipType.java` (`chip_types` table)
- **Purpose:** Represents a supported hardware architecture / microcontroller board variant (e.g., `NodeMCU-32S`, `ESP32-s3`, `ESP32-S3-SuperMini`, `ESP32-C3`, `ESP32-C3-SuperMini`).
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `name` (String, unique): Name of the microcontroller board.
  - `description` (String): Human-readable details.
  - `flashSize` (Integer): Total flash memory size in bytes (e.g., `4194304` for 4MB). Used by the backend to reject oversized firmware binaries before delivery.
  - `createdAt` (LocalDateTime): Creation audit timestamp.
  - `devices` (List<Device>): Devices using this chip type.
  - `firmwareImages` (List<FirmwareImage>): Firmware images compiled for this chip type.

### `Device.java` (`devices` table)
- **Purpose:** Represents an individual registered/paired physical ESP32 node.
- **Key Fields:**
  - `id` (UUID): Unique server-generated device identifier.
  - `name` (String): User-assigned friendly label (e.g., "Living Room Sensor").
  - `chipType` (ChipType): Microcontroller variant (Foreign Key to `chip_types`).
  - `macAddress` (String, unique, 17 chars): Hardware MAC address (`XX:XX:XX:XX:XX:XX`) captured during pairing.
  - `apiKey` (String, unique): Secret token used by the node to authenticate HTTP downloads and status reports.
  - `currentFirmwareVersion` (String): Version of the firmware currently running on the board.
  - `status` (DeviceStatus): Operational state (`UNPAIRED`, `PAIRING`, `PAIRED`, `ACTIVE`, `INACTIVE`).
  - `archived` (boolean, NOT NULL, default `false`): Soft-archive flag added in Stage 13 (`V3__archive_flags.sql`); retains history references instead of hard-deleting retired devices.
  - `lastSeenAt` (LocalDateTime): Last heartbeat timestamp received via MQTT or HTTP.
  - `deviceGroups` (Set<DeviceGroup>): Groups this device belongs to (Many-to-Many via `device_group_memberships`).
  - `updateAssignments` (List<UpdateAssignment>): Direct update assignments targeted at this device.
  - `updateHistories` (List<UpdateHistory>): Complete history log of all update attempts on this device.

### `DeviceGroup.java` (`device_groups` table)
- **Purpose:** Represents a logical collection of devices that can receive updates simultaneously. Groups are either user-created (e.g., "Kitchen Fleet") or automatically created per board type (e.g., `NodeMCU-32S`, `ESP32-s3`, etc.).
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `name` (String, unique): Name of the group.
  - `description` (String): Purpose or location description.
  - `archived` (boolean, NOT NULL, default `false`): Soft-archive flag added in Stage 13 (`V3__archive_flags.sql`).
  - `devices` (Set<Device>): Set of member devices (Many-to-Many via `device_group_memberships`).
  - `updateAssignments` (List<UpdateAssignment>): Batch update assignments targeted at this entire group.

### `FirmwareImage.java` (`firmware_images` table)
- **Purpose:** Represents a compiled `.bin` firmware file uploaded to the backend and ready for distribution.
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `version` (String): Semantic version or build string (e.g., `"1.0.4"`).
  - `chipType` (ChipType): Target board architecture (must match device's chip type).
  - `fileName` (String): Original uploaded file name (e.g., `"firmware_v1.0.4.bin"`).
  - `filePath` (String): Server filesystem path where the binary is securely stored.
  - `fileSize` (Long): Exact size in bytes.
  - `checksum` (String): Cryptographic hash (e.g., SHA-256) for transmission integrity verification.
  - `signature` (String, NOT NULL): Digital cryptographic signature. **Mandatory:** ESP32 nodes verify this signature and reject unsigned binaries.
  - `isGeneric` (Boolean): Indicates whether the binary is general-purpose or device-specific.
  - `archived` (boolean, NOT NULL, default `false`): Soft-archive flag added in Stage 13 (`V3__archive_flags.sql`); preserves metadata for audit history.
  - `description` (String): Release notes or build details.

### `UpdateAssignment.java` (`update_assignments` table)
- **Purpose:** Represents an intent/command to update either an individual device or an entire device group with a specific firmware image.
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `device` (Device, nullable): Target device (if targeted individually).
  - `deviceGroup` (DeviceGroup, nullable): Target group (if targeted as a group).
  - `firmwareImage` (FirmwareImage): Firmware binary to deploy.
  - `status` (UpdateAssignmentStatus): Current status (`PENDING`, `IN_PROGRESS`, `COMPLETED`, `PARTIALLY_COMPLETED`, `FAILED`, `ROLLED_BACK`, `CANCELLED`).

### `UpdateAssignmentTarget.java` (`update_assignment_targets` table) *(Stage 13)*
- **Purpose:** Frozen snapshot of the expected devices for a rollout at assignment creation time, preventing mid-rollout group membership changes from distorting outcome counts.
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `updateAssignment` (UpdateAssignment, FK `assignment_id`, NOT NULL): Owning rollout assignment (`ON DELETE CASCADE`).
  - `device` (Device, FK `device_id`, NOT NULL): Target device expected to receive the update.
  - `chipTypeName` (String, NOT NULL): Snapshot of the device's board name so outcomes remain readable if the device is archived.
  - `lastReportedStatus` (UpdateHistoryStatus, nullable): Latest status reported by this device for this rollout.
  - `createdAt` (LocalDateTime): Snapshot creation timestamp.
- **Constraints:** Unique constraint on `(assignment_id, device_id)`.

### `UpdateHistory.java` (`update_history` table)
- **Purpose:** Immutable audit record of each update attempt executed on a physical device.
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `device` (Device): Physical device that underwent the update.
  - `updateAssignment` (UpdateAssignment, nullable): Associated update assignment.
  - `firmwareImage` (FirmwareImage): Binary that was flashed.
  - `previousVersion` (String): Version before the update attempt.
  - `newVersion` (String): Version intended to be installed.
  - `status` (UpdateHistoryStatus): Execution phase (`STARTED`, `DOWNLOADING`, `DOWNLOADED`, `APPLYING`, `SUCCESS`, `FAILED`, `ROLLED_BACK`).
  - `errorMessage` (String): Diagnostic message if flashing or verification failed.
  - `startedAt` (LocalDateTime): When the update cycle started.
  - `completedAt` (LocalDateTime): When the cycle concluded.

### `PairingSession.java` (`pairing_sessions` & `pairing_session_groups` tables) *(Stage 23)*
- **Purpose:** Tracks short-lived pairing sessions allowing an ESP32 node to exchange an 8-character uppercase alphanumeric `tempId` for permanent credentials.
- **Key Fields:** `id`, `tempId` (unique, `A-Z0-9` only), `deviceName`, `chipType`, `groupIds` (`@ElementCollection`), `status` (`PairingStatus`), `device`, `claimedMacAddress`, `expiresAt`, `claimedAt`, `createdAt`.

### `AdminUser.java` (`admin_users` table) *(Stage 26)*
- **Purpose:** Stores admin accounts for session-based REST and WebSocket authentication (`id`, `username`, `passwordHash` BCrypt, `role`, `enabled`, `createdAt`).

---

## 3. Domain Enums (`enums`)

**Package:** `com.juneth.ota_updates_backend.enums`

### `DeviceStatus.java`
- **Purpose:** Tracks the lifecycle and operational health of an ESP32 node.
  - `UNPAIRED`: Node has not been paired with the backend.
  - `PAIRING`: In the process of initial onboarding and token exchange.
  - `PAIRED`: Successfully paired and registered, idle.
  - `ACTIVE`: Actively sending heartbeats and communicating with the server.
  - `INACTIVE`: Offline / heartbeat expired.

### `UpdateAssignmentStatus.java`
- **Purpose:** High-level status of an update assignment batch or target.
  - `PENDING`: Update queued, not yet sent to device.
  - `IN_PROGRESS`: Device is downloading/applying the update.
  - `COMPLETED`: Every expected device reported success.
  - `PARTIALLY_COMPLETED`: Some devices succeeded, others failed or never reported *(Stage 13)*.
  - `FAILED`: No device succeeded.
  - `ROLLED_BACK`: Every device reverted to its previous version.
  - `CANCELLED`: Assignment withdrawn before any node picked it up (row kept for audit) *(Stage 12)*.

### `UpdateHistoryStatus.java`
- **Purpose:** Granular step-by-step telemetry reported by the ESP32 node during OTA execution.
  - `STARTED`: Node received notification and initiated update procedure.
  - `DOWNLOADING`: HTTP streaming of binary file in progress.
  - `DOWNLOADED`: Binary fully received and checksum/signature validated in RAM.
  - `APPLYING`: Writing binary to inactive OTA partition (`ota_0` or `ota_1`).
  - `SUCCESS`: Node booted from new partition and verified app rollback validity.
  - `FAILED`: Network drop, write error, or signature mismatch during update.
  - `ROLLED_BACK`: Node failed to boot or validation failed, reverted to original partition via ESP-IDF OTA rollback.

### `PairingStatus.java` *(Stage 23)*
- **Purpose:** Tracks lifecycle of a pairing session (`PENDING`, `CLAIMED`, `EXPIRED`, `CANCELLED`).

---

## 4. Data Access Layer (`repository`)

**Package:** `com.juneth.ota_updates_backend.repository`  
Spring Data JPA interfaces providing automated CRUD operations, derived query methods, and JPQL queries.

### `ChipTypeRepository.java`
- Extends `JpaRepository<ChipType, UUID>`.
- `findByName(String name)`: Fetches chip type by board name.
- `existsByName(String name)`: Checks if a board name is already registered.

### `DeviceGroupRepository.java`
- Extends `JpaRepository<DeviceGroup, UUID>`.
- `findByName(String name)`: Look up group by name.
- `existsByName(String name)`: Prevents duplicate group names.

### `DeviceRepository.java`
- Extends `JpaRepository<Device, UUID>`.
- `findByMacAddress(String macAddress)`: Look up node during pairing or HTTP handshake.
- `findByApiKey(String apiKey)`: Authenticates node requests.
- `findByChipTypeId(UUID chipTypeId)`: Finds all devices matching a board architecture.
- `findByStatus(DeviceStatus status)`: Lists devices by status (e.g., all `ACTIVE` nodes).
- `findByDeviceGroupsId(UUID groupId)`: Queries all member devices inside a group.
- `existsByMacAddress(String macAddress)`: Validates MAC uniqueness.
- `existsByApiKey(String apiKey)`: Validates API key uniqueness.

### `FirmwareImageRepository.java`
- Extends `JpaRepository<FirmwareImage, UUID>`.
- `findByChipTypeId(UUID chipTypeId)`: Lists all firmware images built for a chip type.
- `findByChipTypeIdAndVersion(UUID chipTypeId, String version)`: Retrieves specific version for a board.
- `findByVersion(String version)`: Finds images by version string.
- `existsByChipTypeIdAndVersion(UUID chipTypeId, String version)`: Prevents uploading duplicate versions for the same chip type.

### `UpdateAssignmentRepository.java`
- Extends `JpaRepository<UpdateAssignment, UUID>`.
- `findByDeviceId(UUID deviceId)` & `findByDeviceGroupId(UUID groupId)`: Find assignments by target.
- `findByDeviceIdAndStatus(...)` & `findByDeviceGroupIdAndStatus(...)`: Filter assignments by status.
- `findFirstByDeviceIdAndStatusOrderByCreatedAtDesc(...)`: Most recent assignment for a device.
- `findFirstByDeviceGroupIdAndStatusOrderByCreatedAtDesc(...)`: Most recent assignment for a group.
- `existsActiveAssignmentForDeviceAndFirmware(UUID deviceId, UUID firmwareImageId, Collection<UpdateAssignmentStatus> statuses)`: Checks whether a device is an expected target (not yet `SUCCESS`) of an active assignment for a non-archived firmware image, honoring frozen `update_assignment_targets` with legacy fallback *(Stage 17)*.
- `findPendingAssignmentsForDeviceAndChipType(UUID deviceId, UUID chipTypeId, UpdateAssignmentStatus status)`: JPQL query returning assignments matching `chipTypeId`, non-archived firmware, and status. Respects frozen `update_assignment_targets` rows (excluding late joiners and already-`SUCCESS` targets) with a fallback to direct/group membership for legacy rows without target snapshots, ordered newest first *(Stages 15–16)*.
- `findActiveAssignmentsForDevice(UUID deviceId, UpdateAssignmentStatus status)`: Custom JPQL query that queries assignments targeted either **directly at the device** OR **at any group the device belongs to**.
- `existsByFirmwareImageId(UUID firmwareImageId)`: Checks if any assignments reference this firmware image.
- `existsByFirmwareImageIdAndStatus(UUID firmwareImageId, UpdateAssignmentStatus status)`: Checks if any active (e.g. `PENDING`, `IN_PROGRESS`) assignments reference this firmware image.

### `UpdateAssignmentTargetRepository.java` *(Stage 13)*
- Extends `JpaRepository<UpdateAssignmentTarget, UUID>`.
- `findByUpdateAssignmentId(UUID assignmentId)`: Lists all frozen target rows for an assignment.
- `findByUpdateAssignmentIdAndDeviceId(UUID assignmentId, UUID deviceId)`: Looks up one device's target row within an assignment.
- `countByUpdateAssignmentId(UUID assignmentId)`: Total expected device count.
- `countByUpdateAssignmentIdAndLastReportedStatus(UUID assignmentId, UpdateHistoryStatus status)`: Counts targets in a given status.
- `findArchivedTargets(UUID assignmentId)`: Custom JPQL query returning targets whose device has `archived = true`.
- `deleteByUpdateAssignmentId(UUID assignmentId)`: Deletes target rows for an assignment.

### `UpdateHistoryRepository.java`
- Extends `JpaRepository<UpdateHistory, UUID>`.
- `findAllByOrderByCreatedAtDesc()`: Returns all history entries, newest first *(Stage 13)*.
- `findByDeviceIdOrderByCreatedAtDesc(UUID deviceId)`: Full history log for a device.
- `findByUpdateAssignmentIdOrderByCreatedAtDesc(UUID assignmentId)`: History entries generated by an assignment.
- `findByDeviceIdAndStatus(...)`: Filter device history by outcome.
- `findFirstByDeviceIdOrderByCreatedAtDesc(UUID deviceId)`: Inspects the latest update attempt.
- `existsByFirmwareImageId(UUID firmwareImageId)`: Checks if any update history audit logs reference this firmware image.
- `countByFirmwareImageId(UUID firmwareImageId)`: Counts history rows referencing a firmware image *(Stage 13)*.
- `countByUpdateAssignmentId(UUID assignmentId)`: Counts history rows linked to an assignment *(Stage 13)*.
- `findAllForAssignment(UUID assignmentId)`: JPQL query returning all history rows for an assignment, newest first *(Stage 13)*.
- `findForAssignmentAndDevice(UUID assignmentId, UUID deviceId)`: JPQL query returning history rows for one device within an assignment, newest first *(Stage 13)*.

### `PairingSessionRepository.java` *(Stage 23)*
- Extends `JpaRepository<PairingSession, UUID>`.
- `findByTempId(String tempId)`, `existsByTempId(String tempId)`, `findAllByOrderByCreatedAtDesc()`, `findByStatus(PairingStatus status)`.

### `AdminUserRepository.java` *(Stage 26)*
- Extends `JpaRepository<AdminUser, UUID>`.
- `findByUsername(String username)`, `existsByUsername(String username)`.

---

## 5. Request DTOs (`dto.request`)

**Package:** `com.juneth.ota_updates_backend.dto.request`  
Immutable Java records encapsulating incoming JSON payloads with Jakarta Bean Validation.

| Class | Purpose | Key Validations |
|---|---|---|
| `CreateChipTypeRequest` | Register a new board variant | `@NotBlank` name (max 50), `@NotNull` `@Positive` flashSize |
| `UpdateChipTypeRequest` | Update description or flash size | `@Positive` flashSize |
| `CreateDeviceGroupRequest` | Create a new device group | `@NotBlank` name (max 255) |
| `UpdateDeviceGroupRequest` | Rename or describe a group | Max 255 chars |
| `CreateDeviceRequest` | Manually register a device | `@NotBlank` name, `@NotNull` chipTypeId, MAC regex pattern |
| `UpdateDeviceRequest` | Rename device or change status | Name size, status enum |
| `AssignDeviceGroupsRequest` | Assign/replace groups for a device | `@NotNull` Set of group UUIDs |
| `UploadFirmwareMetadataRequest`| Upload binary metadata | `@NotBlank` version, `@NotNull` chipTypeId, **`@NotBlank` signature** |
| `UpdateFirmwareRequest` | Update mutable firmware metadata | Max 1000 chars description, boolean `isGeneric` |
| `CreateUpdateAssignmentRequest`| Schedule an update | `@NotNull` firmwareImageId; `@AssertTrue` XOR (`deviceId` vs `groupId`); optional confirmation flags `confirmOverride`, `confirmUncoveredBoards` *(Stage 12)*, and `abandonPrevious` *(Stage 13)* |
| `RecordUpdateProgressRequest` | ESP32 update progress report | `@NotNull` `status`; optional `assignmentId`, `firmwareImageId`, `previousVersion`, `newVersion`, `errorMessage`, `abandonPrevious` (`isAbandonPrevious()`). Device is resolved from `X-Device-Api-Key` header, not the body *(Stage 13)* |
| `MqttProgressMessage` | Inbound MQTT progress report *(Stage 16)* | `apiKey` (must match topic `device_id`) + `assignmentId`, `firmwareImageId`, `status`, `previousVersion`, `newVersion`, `errorMessage`, `abandonPrevious`; `toProgressRequest()` |
| `MqttStatusMessage` | Inbound MQTT heartbeat/telemetry *(Stage 16)* | `apiKey` (must match topic `device_id`) + `macAddress`, `currentFirmwareVersion`, `status`, `freeHeap`, `rssi` |
| `InitiatePairingRequest` | Start a device pairing session *(Stage 23)* | `@NotBlank` `name`, `@NotNull` `chipTypeId`, optional `groupIds`, optional `ttlMinutes` (`1..60`) |
| `ClaimPairingRequest` | Node claims pairing credentials *(Stage 23)* | `@NotBlank` `tempId` (`^[A-Za-z0-9]{8}$`), `@NotBlank` `macAddress`, optional `currentFirmwareVersion` |
| `LoginRequest` | Admin session login *(Stage 26)* | `@NotBlank` `username`, `@NotBlank` `password` |
| `NodeStatusReport` | Heartbeat & telemetry from node | MAC address, firmware version, status, freeHeap, RSSI |

---

## 6. Response DTOs (`dto.response`)

**Package:** `com.juneth.ota_updates_backend.dto.response`  
Immutable Java records carrying formatted data to API consumers, CLI, or WebSocket clients.

| Class | Purpose | Key Data Included |
|---|---|---|
| `ChipTypeResponse` | Details of a board variant | `id`, `name`, `description`, `flashSize`, `deviceCount`, `createdAt` |
| `DeviceGroupResponse` | Details of a device group | `id`, `name`, `description`, `deviceCount`, `createdAt`, `updatedAt` |
| `DeviceGroupSummaryResponse` | Lightweight group tag | `id`, `name` (embedded inside `DeviceResponse`) |
| `DeviceResponse` | Full status of an ESP32 node | `id`, `name`, `chipTypeId`, `chipTypeName`, `macAddress`, `apiKey`, `currentFirmwareVersion`, `status`, `lastSeenAt`, `groups` |
| `FirmwareImageResponse` | Metadata for uploaded firmware | `id`, `version`, `chipTypeName`, `fileName`, `fileSize`, `checksum`, `signature`, `isGeneric`, `description` (safe: no local file paths) |
| `UpdateAssignmentResponse` | Target assignment status | `id`, target device/group names, `firmwareVersion`, `chipTypeName`, `status`, timestamps |
| `UpdateNotificationPayload` | Outbound MQTT notification payload *(Stage 15)* | `assignmentId`, `firmwareImageId`, `version`, `chipTypeName`, `fileSize`, `checksum`, `signature` |
| `CheckForUpdateResponse` | Response for `GET /api/nodes/check-for-update` *(Stage 15)* | `updateAvailable`, optional firmware/assignment fields (`@JsonInclude(NON_NULL)`, returns `{"updateAvailable": false}` when none pending) |
| `AssignmentOutcomeResponse` | Per-device rollout outcome summary *(Stage 13)* | `assignmentId`, `assignmentStatus`, `target`, `firmwareVersion`, `chipTypeName`, `expectedCount`, `succeededCount`, `failedCount`, `rolledBackCount`, `notReportedCount`, `devices` (`List<DeviceOutcome>` with `deviceArchived`), `options` (`RETRY_FAILED`, `LEAVE_AS_IS`, `UPDATE_INDIVIDUALLY` when `PARTIALLY_COMPLETED`) |
| `UpdateHistoryResponse` | Individual update audit entry | `id`, device name, version transition (`previousVersion` → `newVersion`), `status`, `errorMessage`, durations |
| `PairingSessionResponse` | Pairing session details *(Stage 23)* | `id`, `tempId`, `deviceName`, `chipTypeId`, `chipTypeName`, `groupIds`, `status`, `deviceId`, `claimedMacAddress`, `expiresAt`, `claimedAt`, `createdAt` |
| `ClaimPairingResponse` | One-time credentials returned on claim *(Stage 23)* | `deviceId`, `apiKey`, `deviceName`, `chipTypeName`, `groupNames`, `mqttBrokerHost`, `mqttBrokerPort` |
| `LiveStatusEvent` | STOMP/WebSocket live event *(Stage 25)* | `eventType` (`UPDATE_PROGRESS`, `ASSIGNMENT_STATUS`, `DEVICE_STATUS`, `PAIRING_STATUS`), device/assignment/firmware/telemetry/pairing fields, `timestamp` (`@JsonInclude(NON_NULL)`) |
| `AuthUserResponse` | Authenticated admin session info *(Stage 26)* | `username`, `role`, `authenticated` |
| `ErrorResponse` | Standardized API error response | `timestamp`, `status`, `error`, `message`, `path`, `validationErrors` (field-level validation failures) |

---

## 7. Mapping Components (`mapper`)

**Package:** `com.juneth.ota_updates_backend.mapper`  
Spring `@Component` beans providing clean, bidirectional transformation between database Entities and DTO records.

### `ChipTypeMapper.java`
- `toEntity(CreateChipTypeRequest)`: Converts request into new `ChipType` entity.
- `updateEntity(ChipType, UpdateChipTypeRequest)`: Applies partial updates to an existing `ChipType`.
- `toResponse(ChipType)`: Converts entity to `ChipTypeResponse`, calculating the active device count.

### `DeviceGroupMapper.java`
- `toEntity(CreateDeviceGroupRequest)`: Converts request into new `DeviceGroup` entity.
- `updateEntity(DeviceGroup, UpdateDeviceGroupRequest)`: Applies name or description changes.
- `toResponse(DeviceGroup)`: Converts to `DeviceGroupResponse`, calculating the device count.
- `toSummary(DeviceGroup)`: Extracts lightweight `DeviceGroupSummaryResponse` (id and name).

### `DeviceMapper.java`
- `toEntity(CreateDeviceRequest, ChipType, Set<DeviceGroup>, apiKey)`: Constructs a new `Device` entity with associated chip type, security API key, and initial group memberships.
- `toResponse(Device)`: Transforms device into rich `DeviceResponse`, converting associated groups into `DeviceGroupSummaryResponse` items.

### `FirmwareImageMapper.java`
- `toEntity(UploadFirmwareMetadataRequest, ChipType, fileName, filePath, fileSize, checksum)`: Constructs `FirmwareImage` entity combining request metadata and binary storage attributes.
- `updateEntity(FirmwareImage, UpdateFirmwareRequest)`: Updates mutable attributes (`isGeneric`, `description`) on existing entity.
- `toResponse(FirmwareImage)`: Formats firmware metadata into `FirmwareImageResponse` without exposing backend storage paths.

### `UpdateAssignmentMapper.java`
- `toEntity(Device, DeviceGroup, FirmwareImage)`: Constructs a pending `UpdateAssignment`.
- `toResponse(UpdateAssignment)`: Transforms assignment into `UpdateAssignmentResponse` with target device or group names.

### `UpdateHistoryMapper.java`
- `toEntity(RecordUpdateProgressRequest, Device, UpdateAssignment, FirmwareImage)`: Records a progress/audit step in `UpdateHistory`.
- `toResponse(UpdateHistory)`: Transforms history entity into `UpdateHistoryResponse` for auditing and timeline views.

---

## 8. Data Seeding (`seeder`)

**Package:** `com.juneth.ota_updates_backend.seeder`

### `DataSeeder.java`
- **Purpose:** Spring Boot `CommandLineRunner` component that executes on application startup to seed default hardware configurations.
- **Key Responsibilities:**
  - Seeds the 5 initial supported board variants (`ChipType`) and their flash sizes:
    1. `NodeMCU-32S` (4 MB = 4,194,304 bytes)
    2. `ESP32-s3` (8 MB = 8,388,608 bytes)
    3. `ESP32-S3-SuperMini` (4 MB = 4,194,304 bytes)
    4. `ESP32-C3` (4 MB = 4,194,304 bytes)
    5. `ESP32-C3-SuperMini` (4 MB = 4,194,304 bytes)
  - Automatically seeds the corresponding 5 initial `DeviceGroup` records with matching names.
  - **Idempotency:** Checks existence before inserting (`existsByName`), making it completely safe across multiple application restarts.
  - **Conditional:** Annotated with `@ConditionalOnProperty(name = "app.seeder.enabled", havingValue = "true", matchIfMissing = true)`, allowing it to be disabled via configuration if desired.

---

## 9. Exception Handling (`exception`)

**Package:** `com.juneth.ota_updates_backend.exception`

### `ResourceNotFoundException.java`
- **Purpose:** Thrown when a requested resource (ChipType, Device, Group, etc.) cannot be found by its identifier.
- **HTTP Status:** `404 Not Found`.

### `DuplicateResourceException.java`
- **Purpose:** Thrown when an entity violates uniqueness constraints (e.g. creating a chip type or device with an existing name/MAC).
- **HTTP Status:** `409 Conflict`.

### `InvalidOperationException.java`
- **Purpose:** Thrown when a business logic precondition is violated (e.g., attempting to delete a chip type with active devices attached).
- **HTTP Status:** `400 Bad Request`.

### `GlobalExceptionHandler.java` *(updated Stage 31)*
- **Purpose:** Centralized `@RestControllerAdvice` that intercepts all controller exceptions and converts them into uniform, structured `ErrorResponse` JSON bodies with timestamps, HTTP status codes, error names, human-readable messages, request paths, and optional field-level validation breakdowns. Also handles Spring Security `AccessDeniedException` (`403 Forbidden`, Stage 17) and `MaxUploadSizeExceededException` (`413 Content Too Large`, Stage 31; multipart limit raised to `16MB` in `application.yaml`).

---

## 10. Application Configuration (`config`)

**Package:** `com.juneth.ota_updates_backend.config`

### `SecurityConfig.java` *(updated Stage 28)*
- **Purpose:** Session-based Spring Security configuration (`JSESSIONID`, 24h timeout, BCrypt `PasswordEncoder`, `HttpSessionSecurityContextRepository`, JSON `401`/`403` responses) with cookie-based CSRF protection.
- **CSRF Configuration:**
  - Exposes a `CsrfTokenRepository` bean backed by `CookieCsrfTokenRepository.withHttpOnlyFalse()` (`XSRF-TOKEN` cookie, readable by CLI/JS clients).
  - Uses plain `CsrfTokenRequestAttributeHandler` so clients echo the raw cookie value directly in the `X-XSRF-TOKEN` header on mutating requests (`POST`, `PUT`, `PATCH`, `DELETE`).
  - Exempts `/api/nodes/**` (`X-Device-Api-Key`), `POST /api/pairing/claim` (`tempId`), and `POST /api/auth/login`.
- **Access Rules:**
  - Public: `GET /api/auth/csrf`, `POST /api/auth/login`, `POST /api/auth/logout`, `POST /api/pairing/claim`, `/api/nodes/**` (`X-Device-Api-Key`), `/actuator/health`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`.
  - Authenticated (`ROLE_ADMIN`): `/api/**` (including `GET /api/auth/me`), `/ws`, `/ws-sockjs`.

### `MqttTopics.java` *(Stages 15 & 16)*
- **Purpose:** Central helper for per-device MQTT topic names and parsing.
- **Topics:**
  - `deviceNotify(UUID deviceId)` → `ota/{device_id}/notify`
  - `deviceProgress(UUID deviceId)` → `ota/{device_id}/progress`
  - `deviceStatus(UUID deviceId)` → `ota/{device_id}/status`
  - `PROGRESS_WILDCARD` → `ota/+/progress`
  - `STATUS_WILDCARD` → `ota/+/status`
- **Helpers:** `extractDeviceId(String topic)`, `isProgressTopic(String topic)`, `isStatusTopic(String topic)`.
- Group rollouts do **not** use a shared group notify topic — notifications fan out individually to each compatible node's `ota/{device_id}/notify` topic.

### `MqttConfig.java` *(Stages 15 & 16)*
- **Purpose:** Configures both outbound and inbound MQTT Spring Integration channels and adapters.
- **Key Responsibilities:**
  - Guarded by `@ConditionalOnProperty(name = "app.mqtt.enabled", havingValue = "true", matchIfMissing = true)` so tests can disable broker connections cleanly.
  - Configures `DefaultMqttPahoClientFactory` (`tcp://{broker-host}:{broker-port}`, auto-reconnect, `cleanSession = false` so queued QoS 1 inbound messages survive brief restarts, plus optional `app.mqtt.username` / `app.mqtt.password` credentials added in Stage 20).
  - Outbound: `mqttOutboundChannel` (`DirectChannel`) and `MqttPahoMessageHandler` (`async = true`, default QoS `1`, `retained = false`).
  - Inbound: `mqttInboundChannel` (`DirectChannel`), `MqttPahoMessageDrivenChannelAdapter` (client ID `${app.mqtt.client-id}-inbound`, subscribed to `ota/+/progress` and `ota/+/status`, QoS `1`), and `@ServiceActivator` routing to `MqttSubscriberService.handleInboundMessage(...)`.

### `WebSocketConfig.java` *(Stage 25)*
- **Purpose:** Configures STOMP over WebSocket for real-time status streaming.
- **Endpoints & Broker:**
  - Simple broker on `/topic` with application prefix `/app`.
  - Plain WebSocket endpoint `/ws` and SockJS fallback `/ws-sockjs` (`setAllowedOriginPatterns("*")` for dev).

### `OpenApiConfig.java` *(updated Stage 28)*
- **Purpose:** Configures OpenAPI 3 / Swagger UI (`springdoc-openapi-starter-webmvc-ui:3.3.1`).
- **Details:** Documents API info, realtime channels, `sessionAuth` (`JSESSIONID` cookie), `csrfToken` (`X-XSRF-TOKEN` header matching `XSRF-TOKEN` cookie), and `deviceApiKey` (`X-Device-Api-Key` header). Exposed publicly at `/swagger-ui.html` and `/v3/api-docs`.

---

## 11. Service Layer (`service`)

**Package:** `com.juneth.ota_updates_backend.service`

### `ChipTypeService.java`
- **Purpose:** Business logic coordinator for chip type lifecycle management.
- **Key Responsibilities:**
  - `createChipType`: Validates name uniqueness, saves the `ChipType`, and **automatically creates a corresponding `DeviceGroup`** with the exact matching name if not already existing.
  - `getAllChipTypes`: Returns all registered chip types mapped to `ChipTypeResponse` DTOs with active device counts.
  - `getChipTypeById`: Retrieves single chip type by UUID or throws `ResourceNotFoundException`.
  - `updateChipType`: Updates description and flash memory size.
  - `deleteChipType`: Enforces safety by preventing deletion if devices or firmware images are currently attached.

### `DeviceGroupService.java`
- **Purpose:** Business logic coordinator for device group lifecycle management and group-device membership queries.
- **Key Responsibilities:**
  - `createGroup(CreateDeviceGroupRequest)`: Validates name uniqueness (409 Conflict if duplicate), saves the group, returns `DeviceGroupResponse` with device count.
  - `getAllGroups()`: Returns all groups with device counts mapped to `DeviceGroupResponse`.
  - `getGroupById(UUID)`: Retrieves single group by UUID or throws `ResourceNotFoundException` (404).
  - `getDevicesInGroup(UUID groupId)`: Returns `List<DeviceResponse>` for all devices that are members of the specified group via `DeviceRepository.findByDeviceGroupsId()`.
  - `updateGroup(UUID, UpdateDeviceGroupRequest)`: Updates name and/or description with uniqueness check; returns updated `DeviceGroupResponse`.
  - `deleteGroup(UUID)`: **Safety check** — prevents deletion if the group has any `PENDING` or `IN_PROGRESS` update assignments. Before deletion, dissociates the group from all member devices (clears the Many-to-Many join table `device_group_memberships`) to maintain referential integrity.

### `DeviceService.java`
- **Purpose:** Core business service handling the lifecycle, credentials, and group memberships of ESP32 devices.
- **Key Responsibilities:**
  - `createDevice(CreateDeviceRequest)`: Validates MAC address uniqueness (case-insensitive), verifies the associated `ChipType` exists, generates a secure unique API key, associates initial group IDs (if supplied), and sets initial status to `PAIRED`.
  - `getAllDevices()`: Retrieves all registered devices mapped to `DeviceResponse` with nested group summaries.
  - `getDeviceById(UUID)`: Retrieves device by UUID or throws `ResourceNotFoundException` (404).
  - `getDeviceByMacAddress(String)`: Case-insensitive MAC address lookup for device recognition.
  - `getDeviceByApiKey(String)`: Secure authentication lookup for device communication.
  - `updateDevice(UUID, UpdateDeviceRequest)`: Updates device name and/or status.
  - `addToGroup(UUID deviceId, UUID groupId)`: Associates a device with a group in the `device_group_memberships` join table (blocks with 400 if already a member).
  - `removeFromGroup(UUID deviceId, UUID groupId)`: Removes a device from a group (blocks with 400 if not a member).
  - `deleteDevice(UUID)`: **Safety check** — prevents deletion if the device has any active (`PENDING` or `IN_PROGRESS`) update assignments.

### `FirmwareSignatureService.java` *(Stage 32)*
- **Purpose:** Cryptographically verifies offline-generated ECDSA P-256 (`secp256r1`) + SHA-256 firmware signatures (Base64-encoded ASN.1 DER) during upload before any binary is stored or persisted.
- **Configuration (`app.signing.*`):**
  - `verification-enabled` (`OTA_SIGNING_VERIFICATION_ENABLED`, default `true`)
  - `public-key-path` (`OTA_SIGNING_PUBLIC_KEY_PATH`) — path to SubjectPublicKeyInfo PEM public key
  - `public-key` (`OTA_SIGNING_PUBLIC_KEY`) — optional inline PEM string
- **Key Behavior:** Streams `MultipartFile` bytes into `Signature.getInstance("SHA256withECDSA")`, enforces EC P-256 key type, caches the parsed `PublicKey`, and rejects missing keys, non-P-256 keys, invalid Base64, tampered binaries, or wrong-key signatures with `400 Bad Request` (`InvalidOperationException`).

### `FirmwareStorageService.java`
- **Purpose:** Physical binary file storage management on the local filesystem.
- **Key Responsibilities:**
  - `init()`: Ensures the target storage folder exists at application startup.
  - `store(MultipartFile, String)`: Saves incoming file streams safely, guarding against directory traversal.
  - `calculateSha256(MultipartFile)`: Computes a streaming 64-character SHA-256 hexadecimal hash.
  - `load(String)` / `loadAsResource(String)`: Resolves paths normalized inside `storageLocation` (rejects path traversal), checks `exists() && isReadable()`, and provides `Resource` handles (throwing `ResourceNotFoundException` if missing) *(hardened in Stage 17)*.
  - `delete(String)`: Cleans up physical binary files.

### `FirmwareService.java`
- **Purpose:** Coordinates firmware binary upload validation, storage, listing, filtering, updating, and safe deletion.
- **Key Responsibilities:**
  - `uploadFirmware(MultipartFile, UploadFirmwareMetadataRequest)`:
    - Rejects empty binaries or non-`.bin` file extensions.
    - **Enforces mandatory digital signature** (blocks unsigned firmware).
    - Validates associated `ChipType` existence.
    - Enforces version uniqueness for each chip type (409 Conflict if duplicate version uploaded for the same chip type).
    - **Validates firmware size against chip type flash size** (blocks firmware larger than chip type can accommodate).
    - Delegates streaming SHA-256 calculation and file saving to `FirmwareStorageService`.
    - Persists `FirmwareImage` record with checksum, file size, signature, and stored path.
  - `getAllFirmware()`: Retrieves all uploaded firmware images mapped to `FirmwareImageResponse`.
  - `getFirmwareById(UUID)`: Retrieves firmware metadata by ID or throws `ResourceNotFoundException` (404).
  - `getFirmwareByChipTypeId(UUID)`: Lists firmware images built for a specific chip type; throws 404 if chip type doesn't exist.
  - `getFirmwareByVersion(String)`: Finds firmware images by matching version string across chip families.
  - `updateFirmware(UUID, UpdateFirmwareRequest)`: Updates mutable fields (`isGeneric`, `description`).
  - `loadFirmwareForDevice(UUID firmwareId, Device device)` *(Stage 17)*: Validates device/firmware are not archived, chip type matches, and the device is an expected target of an active (`PENDING`/`IN_PROGRESS`) assignment for that firmware (`403` otherwise); updates `device.lastSeenAt`; returns `FirmwareDownload(firmware, resource, contentLength)`.
  - `deleteFirmware(UUID)`: Safe deletion enforcing referential integrity (blocks deletion if referenced in active assignments or history); deletes physical `.bin` file from disk; removes database record.

**Validation Order in uploadFirmware() (9 steps):**
1. File null/empty check
2. `.bin` extension check  
3. Mandatory digital signature check
4. Version required check
5. Chip type ID required check
6. Verify chip type exists
7. Check for duplicate version for the same chip type
8. **Validate firmware size against chip type flash size** ← **ADDED IN STAGE 10**
9. Calculate SHA-256 checksum

### `UpdateAssignmentService.java`
- **Purpose:** Business logic coordinator for creating and managing update assignments targeting individual devices or device groups.
- **Key Responsibilities:**
  - `createAssignment(CreateUpdateAssignmentRequest)`: Validates `firmwareImageId`, XOR target, firmware existence and non-archived status, delegates to `createForDevice` / `createForGroup` with conflict detection (`AssignmentConflictException` → HTTP 409), **freezes expected target rows into `update_assignment_targets`**, and **publishes outbound MQTT notifications after transaction commit** (`TransactionSynchronization.afterCommit()`).
  - `checkForUpdate(Device)` *(Stage 15)*: Returns the latest pending, non-archived assignment matching the device's chip type (direct or via group membership), or `CheckForUpdateResponse.noUpdate()` when none exists or the device is archived.
  - `getAllAssignments()`, `getById(UUID)`, `getByGroup(UUID)`, `getByDevice(UUID)`, `cancelAssignment(UUID)`.

### `MqttPublisherService.java` *(Stage 15)*
- **Purpose:** Publishes outbound OTA notification JSON payloads over MQTT.
- **Key Responsibilities:**
  - `buildPayload(UpdateAssignment)`: Builds `UpdateNotificationPayload` from the assignment and its `FirmwareImage`.
  - `publishDeviceUpdate(UUID deviceId, UpdateNotificationPayload)`: Serializes payload and sends to `ota/{device_id}/notify` with QoS `1` and `retained = false`; skips cleanly when `app.mqtt.enabled=false` and logs broker errors without throwing.
  - `publishToDevices(Collection<UUID> deviceIds, UpdateNotificationPayload)`: Fans out notifications to every individual compatible node (used for group rollouts).

### `MqttSubscriberService.java` *(Stage 16)*
- **Purpose:** Consumes inbound MQTT messages on `ota/+/progress` and `ota/+/status` with per-message API key verification.
- **Key Responsibilities:**
  - `handleInboundMessage(Message<?>)`: Routes incoming messages by topic (`isProgressTopic` / `isStatusTopic`).
  - `handleProgressMessage(String topic, String jsonPayload)`: Parses `MqttProgressMessage`, verifies `apiKey` matches topic `device_id` and device is not archived, and delegates to `UpdateHistoryService.recordProgress(...)` (safely logs malformed JSON, missing resources, and invalid state transitions).
  - `handleStatusMessage(String topic, String jsonPayload)`: Parses `MqttStatusMessage`, verifies `apiKey` matches topic `device_id` and device is not archived, and updates `lastSeenAt`, `currentFirmwareVersion` (if non-blank), and `status` (if non-null).

### `UpdateHistoryService.java` *(Stage 13)*
- **Purpose:** Manages device update progress reporting, history queries, rollout outcome aggregation, retries, and settlement of partially completed rollouts.
- **Key Responsibilities:**
  - `resolveDevice(String apiKey)`: Looks up a `Device` from the `X-Device-Api-Key` header value (returns `null` if blank or unrecognized).
  - `getAllHistory()`: Lists all `UpdateHistory` entries ordered newest-first.
  - `getById(UUID)`: Retrieves a single history entry by ID or throws `ResourceNotFoundException` (404).
  - `getByDevice(UUID)`: Lists history entries for a device, newest-first.
  - `getByAssignment(UUID)`: Lists history entries linked to an assignment, newest-first.
  - `recordProgress(RecordUpdateProgressRequest, Device)`:
    - Validates `assignmentId`, `firmwareImageId`, and `status` are non-null, verifies `firmwareImageId` matches the assignment's firmware, and verifies the reporting `device` is an expected target of the assignment (against `update_assignment_targets`, with legacy direct/group fallback when no snapshot rows exist).
    - Checks for the device's most recent non-terminal history row.
    - If an open row exists and `status == STARTED` with `abandonPrevious=true`, closes the old row as `FAILED` (`"interrupted — node restarted mid-update"`), updates the previous assignment's target/status if switching assignments, and opens a new `STARTED` row.
    - Otherwise rejects cross-assignment updates (`open.assignment != request.assignment`) and enforces strict progression: `STARTED → DOWNLOADING → DOWNLOADED → APPLYING → SUCCESS / FAILED / ROLLED_BACK`.
    - If no open row exists, requires the initial report to be `STARTED`.
    - Sets `completedAt` on terminal statuses, **updates `UpdateAssignmentTarget.lastReportedStatus`**, and recalculates the parent assignment status via `updateAssignmentStatus(...)` *(Stage 16)*.
    - On `SUCCESS`, updates `device.currentFirmwareVersion` (preferring `newVersion`, falling back to `firmwareImage.getVersion()`) and `device.lastSeenAt` *(Stage 16)*.
  - `getAssignmentOutcome(UUID)`: Builds `AssignmentOutcomeResponse` from frozen `UpdateAssignmentTarget` rows and latest `UpdateHistory` entries, including `deviceArchived` flags and offering settlement options (`RETRY_FAILED`, `LEAVE_AS_IS`, `UPDATE_INDIVIDUALLY`) when status is `PARTIALLY_COMPLETED`.
  - `retryFailed(UUID)`: Re-arms a `FAILED` or `PARTIALLY_COMPLETED` assignment back to `PENDING` and re-publishes MQTT notifications (after commit) only to non-`SUCCESS`, non-archived target devices.
  - `settleAssignment(UUID, String action)`: Settles a `PARTIALLY_COMPLETED` assignment (`LEAVE_AS_IS` retains current state; `UPDATE_INDIVIDUALLY` transitions status to `COMPLETED`; other actions throw `InvalidOperationException`).

### `PairingService.java` *(Stage 23)*
- **Purpose:** Manages short-lived device pairing sessions and permanent credential handoff.
- **Key Responsibilities:**
  - `initiatePairing(InitiatePairingRequest)`: Validates `ChipType` and non-archived `groupIds`, generates unique 8-char alphanumeric `tempId` (`SecureRandom`, default 10m TTL), persists `PENDING` session.
  - `claimPairing(ClaimPairingRequest)`: Validates session exists (`404`), not expired (`400`, persists `EXPIRED`), is `PENDING` (`400`), and MAC is not already registered (`409`); auto-enrolls device into its matching board `DeviceGroup` + configured `groupIds`; generates unique `apiKey`; marks session `CLAIMED`; returns `ClaimPairingResponse` including `app.pairing.advertised-mqtt-host` (or `app.mqtt.broker-host`) and `app.mqtt.broker-port`.
  - `getAllSessions()`, `getByTempId(String)`, `cancelPairing(String)`.

### `AdminUserDetailsService.java` *(Stage 26)*
- **Purpose:** Spring Security `UserDetailsService` loading enabled admin users from `AdminUserRepository` (PostgreSQL).

### `LiveStatusPublisher.java` *(Stage 25)*
- **Purpose:** Broadcasts `LiveStatusEvent` messages over STOMP/WebSocket after transaction commit (`TransactionSynchronization.afterCommit()`), failing soft on send errors.
- **Topics:** `/topic/updates`, `/topic/devices/{deviceId}`, `/topic/assignments/{assignmentId}`, `/topic/pairing/{tempId}`.

---

## 12. REST Controllers (`controller`)

**Package:** `com.juneth.ota_updates_backend.controller`

### `ChipTypeController.java`
- **Base Path:** `/api/chip-types`
- **Endpoints:**
  - `POST /api/chip-types` — Registers a new chip type (201 Created). Auto-creates matching device group.
  - `GET /api/chip-types` — Lists all registered chip types (200 OK).
  - `GET /api/chip-types/{id}` — Fetches chip type details by UUID (200 OK).
  - `PUT /api/chip-types/{id}` — Updates chip type description and/or flash size (200 OK).
  - `DELETE /api/chip-types/{id}` — Deletes unattached chip type (204 No Content).

### `DeviceGroupController.java`
- **Base Path:** `/api/device-groups`
- **Endpoints:**
  - `POST /api/device-groups` — Creates a new device group (201 Created). Validates name uniqueness (409 Conflict).
  - `GET /api/device-groups` — Lists all device groups with device counts (200 OK). Includes the 5 auto-seeded board groups.
  - `GET /api/device-groups/{id}` — Fetches group details by UUID (200 OK) or 404 Not Found.
  - `GET /api/device-groups/{id}/devices` — Lists all devices belonging to the group (200 OK). Returns empty array if no members.
  - `PUT /api/device-groups/{id}` — Updates group name and/or description (200 OK). Validates uniqueness on rename (409 Conflict).
  - `DELETE /api/device-groups/{id}` — Deletes the group (204 No Content). Blocks with 400 Bad Request if active (PENDING/IN_PROGRESS) update assignments exist. Cascades device dissociation before deletion.

### `DeviceController.java`
- **Base Path:** `/api/devices`
- **Endpoints:**
  - `POST /api/devices` — Registers a new ESP32 device with auto-generated API key and optional initial groups (201 Created).
  - `GET /api/devices` — Lists all registered devices with their chip types, statuses, and groups (200 OK).
  - `GET /api/devices/{id}` — Fetches device by UUID (200 OK) or 404 Not Found.
  - `GET /api/devices/by-mac/{macAddress}` — Looks up device by MAC address (200 OK).
  - `GET /api/devices/by-api-key/{apiKey}` — Looks up device by API key for authentication (200 OK).
  - `PUT /api/devices/{id}` — Updates device name and/or status (200 OK).
  - `POST /api/devices/{deviceId}/groups/{groupId}` — Enrolls device into a group (200 OK).
  - `DELETE /api/devices/{deviceId}/groups/{groupId}` — Removes device from a group (200 OK).
  - `DELETE /api/devices/{id}` — Deletes device safely (204 No Content). Blocks with 400 Bad Request if active update assignments exist.

### `FirmwareController.java`
- **Base Path:** `/api/firmware`
- **Endpoints:**
  - `POST /api/firmware/upload` (consumes `multipart/form-data`) — Uploads a firmware binary (`.bin`) along with metadata and mandatory signature (201 Created). Supports both `@RequestPart("metadata")` JSON parts and standard form-data parameters.
  - `GET /api/firmware` — Lists all uploaded firmware images (200 OK).
  - `GET /api/firmware/{id}` — Fetches metadata for an uploaded firmware image by UUID (200 OK) or 404 Not Found.
  - `GET /api/firmware/by-chip-type/{chipTypeId}` — Lists firmware images built for a specific chip type (200 OK).
  - `GET /api/firmware/by-version/{version}` — Finds firmware images matching a given version (200 OK).
  - `PUT /api/firmware/{id}` — Updates firmware mutable metadata such as description and generic flag (200 OK).
  - `DELETE /api/firmware/{id}` — Deletes firmware record and removes binary file from disk (204 No Content). Blocks with 400 Bad Request if referenced in active assignments or history.

### `UpdateAssignmentController.java`
- **Base Path:** `/api/update-assignments`
- **Endpoints:**
  - `POST /api/update-assignments` — Creates a new update assignment for an individual device or device group (201 Created). Validates XOR target (`deviceId` XOR `groupId` via `@AssertTrue` in `CreateUpdateAssignmentRequest`), chip type compatibility between device and firmware, and blocks creation if the target device/group already has a `PENDING` or `IN_PROGRESS` assignment. Returns 400 Bad Request for validation failures (both/neither target specified, chip type mismatch). Returns `UpdateAssignmentResponse` with target device/group name, firmware version, and assignment status.
  - `GET /api/update-assignments` — Lists all update assignments (200 OK).
  - `GET /api/update-assignments/{id}` — Retrieves a specific assignment by UUID (200 OK) or 404 Not Found. Returns `UpdateAssignmentResponse` with target device/group names, firmware version, chip type name, and status.
  - `GET /api/update-assignments/by-group/{groupId}` — Lists all assignments targeting a group, newest first (200 OK).
  - `GET /api/update-assignments/by-device/{deviceId}` — Lists all assignments reaching a device directly or via any group, newest first (200 OK).
  - `DELETE /api/update-assignments/{id}` — Cancels a `PENDING` assignment (status set to `CANCELLED`, row kept for audit; 400 Bad Request if not `PENDING`).

### `NodeUpdateController.java` *(Stages 13, 15 & 17)*
- **Base Path:** `/api/nodes`
- **Endpoints:**
  - `GET /api/nodes/check-for-update` *(Stage 15)* — Authenticates via `X-Device-Api-Key` (`401` if missing/unrecognized) and returns pending firmware metadata matching the device's chip type, or `200 OK` with `{"updateAvailable": false}` if none is queued or the device/firmware is archived.
  - `GET /api/nodes/firmware/{firmwareId}/download` *(Stage 17)* — Authenticates via `X-Device-Api-Key` (`401` if missing/unrecognized), requires an active assignment targeting the device (`403` otherwise), updates `device.lastSeenAt`, and streams the `.bin` binary with `Content-Type: application/octet-stream`, `Content-Length`, `Content-Disposition`, `X-Firmware-Version`, `X-Firmware-Checksum`, and `X-Firmware-Signature`.
  - `POST /api/nodes/update-progress` *(Stage 13)* — Records a single OTA progress step reported by a node (200 OK). Authenticates the device solely via the `X-Device-Api-Key` header (never from the request body); returns `401 Unauthorized` if missing or unrecognized. Enforces the strict status transition machine via `UpdateHistoryService.recordProgress(...)` (400 on invalid transitions).

### `UpdateHistoryController.java` *(Stage 13)*
- **Base Path:** `/api/update-history`
- **Endpoints:**
  - `GET /api/update-history` — Lists all update history records, newest-first (200 OK).
  - `GET /api/update-history/{id}` — Retrieves a single history entry by UUID (200 OK) or 404 Not Found.
  - `GET /api/update-history/device/{deviceId}` — Lists update history for a device, newest-first (200 OK).
  - `GET /api/update-history/assignment/{assignmentId}` — Lists update history for an assignment, newest-first (200 OK).
  - `GET /api/update-history/assignment/{assignmentId}/outcome` — Returns `AssignmentOutcomeResponse` aggregating expected vs reported device outcomes for a rollout (200 OK).
  - `POST /api/update-history/assignment/{assignmentId}/retry` — Re-arms a `FAILED` or `PARTIALLY_COMPLETED` assignment to `PENDING` (200 OK).
  - `POST /api/update-history/assignment/{assignmentId}/settle?action=LEAVE_AS_IS|UPDATE_INDIVIDUALLY` — Settles a `PARTIALLY_COMPLETED` assignment (200 OK; defaults `action` to `LEAVE_AS_IS`).

### `PairingController.java` *(Stage 23)*
- **Base Path:** `/api/pairing`
- **Endpoints:**
  - `POST /api/pairing/initiate` — Creates a `PENDING` pairing session with an 8-char alphanumeric `tempId` (201 Created).
  - `POST /api/pairing/claim` — Claims a `PENDING` session by `tempId` + `macAddress`, creates the `Device`, and returns `deviceId`, `apiKey`, `groupNames`, `mqttBrokerHost`, and `mqttBrokerPort` (200 OK; `409` on duplicate MAC).
  - `GET /api/pairing` — Lists all pairing sessions, newest first (200 OK).
  - `GET /api/pairing/{tempId}` — Retrieves a pairing session status by `tempId` (200 OK or 404 Not Found).
  - `DELETE /api/pairing/{tempId}` — Cancels a `PENDING` pairing session (200 OK or 400 Bad Request).

### `AuthController.java` *(updated Stage 28)*
- **Base Path:** `/api/auth`
- **Endpoints:**
  - `GET /api/auth/csrf` — Eagerly resolves the deferred `CsrfToken`, emits the `XSRF-TOKEN` cookie, and returns `{headerName, parameterName, token}` (`200 OK`).
  - `POST /api/auth/login` — Authenticates username/password, saves `SecurityContext` into `HttpSession` (`JSESSIONID` cookie, 24h timeout), rotates/emits a fresh `XSRF-TOKEN` cookie, returns `AuthUserResponse` (`200 OK` or `401` JSON).
  - `POST /api/auth/logout` — Invalidates `HttpSession`, clears `SecurityContext`, clears `XSRF-TOKEN` cookie (`200 OK`; requires valid `X-XSRF-TOKEN`).
  - `GET /api/auth/me` — Returns current authenticated admin (`200 OK` or `401`).

---

## Initial Board Groups Requirement

The initial automatically created board groups corresponding to supported chip types are:
1. `NodeMCU-32S`
2. `ESP32-s3`
3. `ESP32-S3-SuperMini`
4. `ESP32-C3`
5. `ESP32-C3-SuperMini`
