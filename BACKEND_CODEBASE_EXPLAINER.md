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
       │ 1                              │ 1
       │                                │
       ▼ *                              ▼ *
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
  - `description` (String): Release notes or build details.

### `UpdateAssignment.java` (`update_assignments` table)
- **Purpose:** Represents an intent/command to update either an individual device or an entire device group with a specific firmware image.
- **Key Fields:**
  - `id` (UUID): Primary key.
  - `device` (Device, nullable): Target device (if targeted individually).
  - `deviceGroup` (DeviceGroup, nullable): Target group (if targeted as a group).
  - `firmwareImage` (FirmwareImage): Firmware binary to deploy.
  - `status` (UpdateAssignmentStatus): Current status (`PENDING`, `IN_PROGRESS`, `COMPLETED`, `FAILED`, `ROLLED_BACK`).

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
  - `PENDING`: Queued, awaiting pickup or push notification.
  - `IN_PROGRESS`: Device(s) currently downloading or applying the update.
  - `COMPLETED`: Successfully flashed on all target nodes.
  - `FAILED`: Update process failed.
  - `ROLLED_BACK`: Update failed and node safely rolled back to previous firmware partition.

### `UpdateHistoryStatus.java`
- **Purpose:** Granular step-by-step telemetry reported by the ESP32 node during OTA execution.
  - `STARTED`: Node received notification and initiated update procedure.
  - `DOWNLOADING`: HTTP streaming of binary file in progress.
  - `DOWNLOADED`: Binary fully received and checksum/signature validated in RAM.
  - `APPLYING`: Writing binary to inactive OTA partition (`ota_0` or `ota_1`).
  - `SUCCESS`: Node booted from new partition and verified app rollback validity.
  - `FAILED`: Network drop, write error, or signature mismatch during update.
  - `ROLLED_BACK`: Node failed to boot or validation failed, reverted to original partition via ESP-IDF OTA rollback.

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
- `findActiveAssignmentsForDevice(UUID deviceId, UpdateAssignmentStatus status)`: Custom JPQL query that queries assignments targeted either **directly at the device** OR **at any group the device belongs to**.
- `existsByFirmwareImageId(UUID firmwareImageId)`: Checks if any assignments reference this firmware image.
- `existsByFirmwareImageIdAndStatus(UUID firmwareImageId, UpdateAssignmentStatus status)`: Checks if any active (e.g. `PENDING`, `IN_PROGRESS`) assignments reference this firmware image.

### `UpdateHistoryRepository.java`
- Extends `JpaRepository<UpdateHistory, UUID>`.
- `findByDeviceIdOrderByCreatedAtDesc(UUID deviceId)`: Full history log for a device.
- `findByUpdateAssignmentIdOrderByCreatedAtDesc(UUID assignmentId)`: History entries generated by an assignment.
- `findByDeviceIdAndStatus(...)`: Filter device history by outcome.
- `findFirstByDeviceIdOrderByCreatedAtDesc(UUID deviceId)`: Inspects the latest update attempt.
- `existsByFirmwareImageId(UUID firmwareImageId)`: Checks if any update history audit logs reference this firmware image.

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
| `CreateUpdateAssignmentRequest`| Schedule an update | `@NotNull` firmwareId; `@AssertTrue` ensuring either deviceId or groupId is specified (not both); XOR validation ensures mutually exclusive targeting |
| `RecordUpdateProgressRequest` | ESP32 update progress report | `@NotNull` deviceId, firmwareImageId, status |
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
| `UpdateHistoryResponse` | Individual update audit entry | `id`, device name, version transition (`previousVersion` → `newVersion`), `status`, `errorMessage`, durations |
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

### `GlobalExceptionHandler.java`
- **Purpose:** Centralized `@RestControllerAdvice` that intercepts all controller exceptions and converts them into uniform, structured `ErrorResponse` JSON bodies with timestamps, HTTP status codes, error names, human-readable messages, request paths, and optional field-level validation breakdowns.

---

## 10. Application Configuration (`config`)

**Package:** `com.juneth.ota_updates_backend.config`

### `SecurityConfig.java`
- **Purpose:** Initial development security configuration allowing unauthenticated access to REST API endpoints until Stage 26 (Session Authentication).
- **Key Responsibilities:**
  - Disables CSRF and CORS for headless API calls and CLI testing.
  - Configures `SecurityFilterChain` permitting all HTTP requests during development.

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

### `FirmwareStorageService.java`
- **Purpose:** Physical binary file storage management on the local filesystem.
- **Key Responsibilities:**
  - `init()`: Ensures the target storage folder exists at application startup.
  - `store(MultipartFile, String)`: Saves incoming file streams safely, guarding against directory traversal.
  - `calculateSha256(MultipartFile)`: Computes a streaming 64-character SHA-256 hexadecimal hash.
  - `load(String)` / `loadAsResource(String)`: Resolves and provides `Resource` handles for streaming firmware to devices.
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
  - `createAssignment(CreateUpdateAssignmentRequest)`: Creates a new `UpdateAssignment` after comprehensive validation:
    - **Validates required fields and mutually exclusive target**: Ensures `firmwareImageId` is provided and exactly one of `deviceId` or `groupId` is specified (XOR validation via `@AssertTrue` in `CreateUpdateAssignmentRequest`).
    - **Validates firmware image exists** and resolves its chip type.
    - **Validates chip type compatibility**: When targeting a device, ensures the device's chip type matches the firmware's chip type (400 Bad Request if mismatch).
    - **Checks for active assignments**: Prevents creating new `PENDING` or `IN_PROGRESS` assignments if the target device/group already has an active assignment (400 Bad Request).
    - **Creates the `UpdateAssignment` entity** via mapper with default `PENDING` status.
    - **Persists and returns** the `UpdateAssignmentResponse` DTO.
  - `getAllAssignments()`: Returns all update assignments mapped to `UpdateAssignmentResponse` DTOs.
  - `getById(UUID)`: Retrieves a single assignment by UUID or throws `ResourceNotFoundException` (404).

**Method: `createAssignment(CreateUpdateAssignmentRequest)`**
1. Validate `firmwareImageId` is not null (400 if missing)
2. Validate XOR target: exactly one of `deviceId` or `groupId` must be provided (400 if invalid)
3. Fetch `FirmwareImage` by ID or throw 404
4. If `deviceId` target: fetch device, verify chip type compatibility, check for existing PENDING and IN_PROGRESS assignments
5. If `groupId` target: fetch group, check for existing PENDING and IN_PROGRESS assignments
6. Build assignment entity via mapper
7. Persist via repository save()
8. Return DTO response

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

---

## Initial Board Groups Requirement

The initial automatically created board groups corresponding to supported chip types are:
1. `NodeMCU-32S`
2. `ESP32-s3`
3. `ESP32-S3-SuperMini`
4. `ESP32-C3`
5. `ESP32-C3-SuperMini`
