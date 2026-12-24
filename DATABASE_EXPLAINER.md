# ESP32 OTA Update System — Database Schema Explainer

This document provides a comprehensive architectural breakdown of the PostgreSQL relational database schema for the ESP32 OTA Update System (`ota_updates_db`), managed via Flyway database migrations and mapped through Spring Data JPA entities.

---

## 📊 Entity Relationship Diagram (ERD)

```
┌──────────────────┐               ┌───────────────────────────┐               ┌──────────────────┐
│    ChipTypes     │               │          Devices          │               │   DeviceGroups   │
├──────────────────┤               ├───────────────────────────┤               ├──────────────────┤
│ PK id            │               │ PK id                     │               │ PK id            │
│    name (UQ)     │               │    name                   │               │    name (UQ)     │
│    description   │               │    mac_address (UQ)       │               │    description   │
│    flash_size    │               │    api_key (UQ)           │               │    created_at    │
│    created_at    │               │    current_fw_version     │               │    updated_at    │
└──────────────────┘               │    status                 │               └────────┬─────────┘
         │                         │    last_seen_at           │                        │
         │ 1                       │    created_at             │                        │
         │                         │    updated_at             │                        │
         ▼ *                       └───────────┬───────────────┘                        │
┌──────────────────┐                               │                                        │
│  FirmwareImages  │                               │ 1                                      │
├──────────────────┤                               │                                        │
│ PK id            │                               ▼ *                                      │
│    version       │               ┌───────────────────────────┐                            │
│    file_name     │               │ device_group_memberships  │                            │
│    file_path     │               ├───────────────────────────┤                            │
│    file_size     │               │ PK,FK device_id           │ * ─────────────────────────┘
│    checksum      │               │ PK,FK group_id            │
│    signature (*) │               └───────────┬───────────────┘
│    is_generic    │                           │
│    description   │                           │ 1
│    created_at    │                           │
│    updated_at    │                           ▼ *
└────────┬─────────┘               ┌───────────────────────────┐
         │                         │     UpdateAssignments     │
         │ 1                       ├───────────────────────────┤
         │                         │ PK id                     │
         │                         │ FK device_id (nullable)   │
         │                         │ FK group_id (nullable)    │
         │                         │ FK firmware_image_id      │
         │                         │    status                 │
         │                         │    created_at             │
         │                         │    updated_at             │
         │                         └───────────┬───────────────┘
         │                                     │
         │                                     │ 1
         │                                     │
         │                                     ▼ *
         │                         ┌───────────────────────────┐
         └───────────────────────> │      UpdateHistories      │
                                   ├───────────────────────────┤
                                   │ PK id                     │
                                   │ FK device_id              │
                                   │ FK update_assignment_id   │
                                   │ FK firmware_image_id      │
                                   │    previous_version       │
                                   │    new_version            │
                                   │    status                 │
                                   │    error_message          │
                                   │    started_at             │
                                   │    completed_at           │
                                   │    created_at             │
                                   └───────────────────────────┘
```
*\* Note: `signature` on `firmware_images` is strictly `NOT NULL` for security enforcement.*

---

## 🗄️ Detailed Table Explanations

### 1. `chip_types` Table
- **Purpose:** Defines supported microcontroller board architectures and hardware specifications.
- **Columns:**
  - `id` (UUID, PK): Unique identifier.
  - `name` (VARCHAR, UNIQUE, NOT NULL): Board name (e.g., `NodeMCU-32S`, `ESP32-s3`, `ESP32-S3-SuperMini`, `ESP32-C3`, `ESP32-C3-SuperMini`).
  - `description` (TEXT): Human-readable board specifications.
  - `flash_size` (INTEGER): Total flash memory capacity in bytes (e.g., `4194304` for 4MB). Used by the backend during firmware uploads to reject binaries exceeding physical storage limits.
  - `created_at` (TIMESTAMP, NOT NULL): Audit timestamp.
- **Relationships:**
  - One-to-Many with `devices` (A chip type has many registered devices).
  - One-to-Many with `firmware_images` (A chip type has many compiled firmware versions).

### 2. `device_groups` Table
- **Purpose:** Logical groupings of devices for batch OTA deployments and organization. Auto-created matching chip types on startup, plus user-created custom groups.
- **Columns:**
  - `id` (UUID, PK): Unique identifier.
  - `name` (VARCHAR, UNIQUE, NOT NULL): Group name.
  - `description` (TEXT): Purpose or location description.
  - `created_at` (TIMESTAMP, NOT NULL): Audit timestamp.
  - `updated_at` (TIMESTAMP, NOT NULL): Modification timestamp.
- **Relationships:**
  - Many-to-Many with `devices` via join table `device_group_memberships`.
  - One-to-Many with `update_assignments` (A group can receive batch update assignments).

### 3. `device_group_memberships` (Join Table)
- **Purpose:** Resolves the Many-to-Many relationship between `devices` and `device_groups`. Allows a single device to belong to multiple groups (e.g., its hardware chip type group + custom location groups).
- **Columns:**
  - `device_id` (UUID, FK → `devices.id`, PK): Member device.
  - `group_id` (UUID, FK → `device_groups.id`, PK): Target group.

### 4. `devices` Table
- **Purpose:** Represents physical, registered ESP32 IoT nodes in the field.
- **Columns:**
  - `id` (UUID, PK): Unique server-assigned identifier.
  - `name` (VARCHAR, NOT NULL): User-assigned friendly label (e.g., "Living Room Sensor").
  - `chip_type_id` (UUID, FK → `chip_types.id`, NOT NULL): Hardware architecture variant.
  - `mac_address` (VARCHAR(17), UNIQUE, NOT NULL): Physical MAC address (`XX:XX:XX:XX:XX:XX`).
  - `api_key` (VARCHAR, UNIQUE, NOT NULL): Secure random secret token used by the node to authenticate HTTP downloads and status reports.
  - `current_firmware_version` (VARCHAR): Currently running firmware version string.
  - `status` (VARCHAR, NOT NULL): Lifecycle state (`UNPAIRED`, `PAIRING`, `PAIRED`, `ACTIVE`, `INACTIVE`).
  - `last_seen_at` (TIMESTAMP): Last heartbeat received.
  - `created_at` (TIMESTAMP, NOT NULL): Registration audit timestamp.
  - `updated_at` (TIMESTAMP, NOT NULL): Modification timestamp.
- **Relationships:**
  - Many-to-One with `chip_types`.
  - Many-to-Many with `device_groups` via `device_group_memberships`.
  - One-to-Many with `update_assignments` (Direct targeted updates).
  - One-to-Many with `update_history` (Audit trail of update attempts).

### 5. `firmware_images` Table
- **Purpose:** Metadata repository for compiled `.bin` firmware binaries stored on the server filesystem.
- **Columns:**
  - `id` (UUID, PK): Unique identifier.
  - `version` (VARCHAR, NOT NULL): Semantic version string (e.g., `v1.0.4`).
  - `chip_type_id` (UUID, FK → `chip_types.id`, NOT NULL): Compatible hardware architecture.
  - `file_name` (VARCHAR): Original uploaded filename.
  - `file_path` (VARCHAR): Secure filesystem storage path.
  - `file_size` (BIGINT): Exact file size in bytes.
  - `checksum` (VARCHAR): SHA-256 cryptographic hash (64-char hex) for transmission verification.
  - `signature` (TEXT, **NOT NULL**): Digital cryptographic signature. **Mandatory security constraint:** ESP32 nodes verify this signature before flashing and reject unsigned binaries.
  - `is_generic` (BOOLEAN, NOT NULL): Whether the build is general-purpose.
  - `description` (TEXT): Release notes / build details.
  - `created_at` (TIMESTAMP, NOT NULL): Upload audit timestamp.
  - `updated_at` (TIMESTAMP, NOT NULL): Modification timestamp.
- **Relationships:**
  - Many-to-One with `chip_types`.
  - One-to-Many with `update_assignments`.
  - One-to-Many with `update_history`.

### 6. `update_assignments` Table
- **Purpose:** Represents an intent/command to update either an individual device or an entire device group with a specific firmware image.
- **Columns:**
  - `id` (UUID, PK): Unique identifier.
  - `device_id` (UUID, FK → `devices.id`, NULLABLE): Target device (mutually exclusive with `group_id`).
  - `device_group_id` (UUID, FK → `device_groups.id`, NULLABLE): Target group (mutually exclusive with `device_id`).
  - `firmware_image_id` (UUID, FK → `firmware_images.id`, NOT NULL): Firmware to deploy.
  - `status` (VARCHAR, NOT NULL): Rollout status (`PENDING`, `IN_PROGRESS`, `COMPLETED`, `FAILED`, `ROLLED_BACK`).
  - `created_at` (TIMESTAMP, NOT NULL): Assignment audit timestamp.
  - `updated_at` (TIMESTAMP, NOT NULL): Modification timestamp.
- **Relationships:**
  - Many-to-One with `devices` (optional).
  - Many-to-One with `device_groups` (optional).
  - Many-to-One with `firmware_images`.
  - One-to-Many with `update_history`.

### 7. `update_history` Table
- **Purpose:** Immutable audit log recording every step and outcome of firmware update executions on physical nodes.
- **Columns:**
  - `id` (UUID, PK): Unique identifier.
  - `device_id` (UUID, FK → `devices.id`, NOT NULL): Target physical node.
  - `update_assignment_id` (UUID, FK → `update_assignments.id`, NULLABLE): Associated assignment.
  - `firmware_image_id` (UUID, FK → `firmware_images.id`, NOT NULL): Firmware flashed.
  - `previous_version` (VARCHAR): Version before update.
  - `new_version` (VARCHAR): Target version.
  - `status` (VARCHAR, NOT NULL): Execution step (`STARTED`, `DOWNLOADING`, `DOWNLOADED`, `APPLYING`, `SUCCESS`, `FAILED`, `ROLLED_BACK`).
  - `error_message` (TEXT): Diagnostic logs if update failed.
  - `started_at` (TIMESTAMP): Cycle start time.
  - `completed_at` (TIMESTAMP): Cycle completion time.
  - `created_at` (TIMESTAMP, NOT NULL): Record creation audit timestamp.
- **Relationships:**
  - Many-to-One with `devices`.
  - Many-to-One with `update_assignments`.
  - Many-to-One with `firmware_images`.

---

## 🔒 Key Database Constraints & Integrity Rules

1. **Mandatory Firmware Signing:** The `signature` column on `firmware_images` has a strict `NOT NULL` database constraint and JPA annotation. Unsigned firmware cannot be persisted.
2. **Flash Size Safety:** `chip_types.flash_size` enforces that uploaded firmware binaries cannot exceed hardware memory capacity.
3. **Referential Integrity & Safe Deletion:**
   - Deleting a `ChipType` is blocked if devices or firmware images reference it.
   - Deleting a `DeviceGroup` dissociates all devices via join table cleanup and is blocked if active (`PENDING` or `IN_PROGRESS`) update assignments exist.
   - Deleting a `Device` is blocked if active update assignments exist.
   - Deleting a `FirmwareImage` cleans up physical `.bin` files from disk and is blocked if referenced in active assignments or history logs.
4. **Uniqueness Constraints:**
   - `chip_types.name` (Unique board names)
   - `device_groups.name` (Unique group names)
   - `devices.mac_address` (Unique physical hardware identifier, 17 chars)
   - `devices.api_key` (Unique secure device token)
   - `firmware_images (chip_type_id, version)` (Unique version per board architecture)
