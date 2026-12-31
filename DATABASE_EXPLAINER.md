# ESP32 OTA Update System — Database Schema Explainer

Complete architectural breakdown of the PostgreSQL relational database schema (`ota_updates_db`), managed via Flyway migrations (`V1`–`V5`) and mapped through Spring Data JPA entities.

**Total Tables:** 11 (9 domain/auth tables + 2 join tables)  
**Latest Migration:** `V5__admin_users.sql`

---

## 📊 Entity Relationship Diagram (ERD)

```mermaid
erDiagram
    chip_types ||--o{ devices : "classifies"
    chip_types ||--o{ firmware_images : "targets"
    chip_types ||--o{ pairing_sessions : "provisions"

    devices ||--o{ device_group_memberships : "belongs to"
    device_groups ||--o{ device_group_memberships : "contains"

    devices ||--o{ update_assignments : "direct target (optional)"
    device_groups ||--o{ update_assignments : "group target (optional)"
    firmware_images ||--o{ update_assignments : "deploys"

    update_assignments ||--o{ update_assignment_targets : "freezes expected set"
    devices ||--o{ update_assignment_targets : "expected target"

    devices ||--o{ update_history : "reports"
    update_assignments ||--o{ update_history : "tracks"
    firmware_images ||--o{ update_history : "flashes"

    pairing_sessions ||--o{ pairing_session_groups : "auto-enrolls"
    device_groups ||--o{ pairing_session_groups : "assigned to"
    devices ||--o{ pairing_sessions : "claimed as (optional)"

    chip_types {
        uuid id PK
        varchar name UK "NOT NULL (50)"
        text description
        integer flash_size "bytes"
        timestamp created_at "NOT NULL"
    }

    device_groups {
        uuid id PK
        varchar name UK "NOT NULL (255)"
        text description
        boolean archived "NOT NULL DEFAULT false"
        timestamp created_at "NOT NULL"
        timestamp updated_at "NOT NULL"
    }

    device_group_memberships {
        uuid device_id PK,FK
        uuid group_id PK,FK
        timestamp created_at "NOT NULL"
    }

    devices {
        uuid id PK
        varchar name "NOT NULL (255)"
        uuid chip_type_id FK "NOT NULL"
        varchar mac_address UK "NOT NULL (17)"
        varchar api_key UK "NOT NULL (255)"
        varchar current_firmware_version "(100)"
        varchar status "NOT NULL DEFAULT 'UNPAIRED'"
        boolean archived "NOT NULL DEFAULT false"
        timestamp last_seen_at
        timestamp created_at "NOT NULL"
        timestamp updated_at "NOT NULL"
    }

    firmware_images {
        uuid id PK
        varchar version "NOT NULL (100)"
        uuid chip_type_id FK "NOT NULL"
        varchar file_name "(255)"
        varchar file_path "(500)"
        bigint file_size
        varchar checksum "(64, SHA-256)"
        text signature "NOT NULL"
        boolean is_generic "NOT NULL DEFAULT false"
        text description
        boolean archived "NOT NULL DEFAULT false"
        timestamp created_at "NOT NULL"
        timestamp updated_at "NOT NULL"
    }

    update_assignments {
        uuid id PK
        uuid device_id FK "nullable"
        uuid group_id FK "nullable"
        uuid firmware_id FK "NOT NULL"
        varchar status "NOT NULL DEFAULT 'PENDING'"
        timestamp created_at "NOT NULL"
        timestamp updated_at "NOT NULL"
    }

    update_assignment_targets {
        uuid id PK
        uuid assignment_id FK "NOT NULL"
        uuid device_id FK "NOT NULL"
        varchar chip_type_name "NOT NULL (100)"
        varchar last_reported_status "(50)"
        timestamp created_at "NOT NULL"
    }

    update_history {
        uuid id PK
        uuid device_id FK "NOT NULL"
        uuid assignment_id FK "nullable"
        uuid firmware_id FK "NOT NULL"
        varchar previous_version "(100)"
        varchar new_version "(100)"
        varchar status "NOT NULL DEFAULT 'STARTED'"
        text error_message
        timestamp started_at "NOT NULL"
        timestamp completed_at
        timestamp created_at "NOT NULL"
    }

    pairing_sessions {
        uuid id PK
        varchar temp_id UK "NOT NULL (16)"
        varchar device_name "NOT NULL (255)"
        uuid chip_type_id FK "NOT NULL"
        varchar status "NOT NULL (20)"
        uuid device_id FK "nullable"
        varchar claimed_mac_address "(17)"
        timestamp expires_at "NOT NULL"
        timestamp claimed_at
        timestamp created_at "NOT NULL"
    }

    pairing_session_groups {
        uuid pairing_session_id PK,FK
        uuid group_id PK,FK
    }

    admin_users {
        uuid id PK
        varchar username UK "NOT NULL (100)"
        varchar password_hash "NOT NULL (BCrypt)"
        varchar role "NOT NULL DEFAULT 'ADMIN'"
        boolean enabled "NOT NULL DEFAULT true"
        timestamp created_at "NOT NULL"
    }
```

---

## 🔄 Flyway Migration History

| Migration | File | Summary |
|---|---|---|
| **V1** | `V1__initial_schema.sql` | Core tables (`chip_types`, `device_groups`, `devices`, `firmware_images`, `update_assignments`, `update_history`) and initial indexes. |
| **V2** | `V2__update_device_model.sql` | Added `chip_types.flash_size`, `devices.mac_address` (`NOT NULL UNIQUE`), made `firmware_images.signature` `NOT NULL`, replaced `devices.group_id` with `device_group_memberships` join table. |
| **V3** | `V3__archive_flags.sql` | Added soft-archive `archived` columns on `devices`, `firmware_images`, and `device_groups`; added `update_assignment_targets` table to freeze expected rollout targets at creation time. |
| **V4** | `V4__pairing_sessions.sql` | Added `pairing_sessions` and `pairing_session_groups` tables for short-lived 8-char alphanumeric pairing codes. |
| **V5** | `V5__admin_users.sql` | Added `admin_users` table for PostgreSQL-backed session authentication (BCrypt password hashes). |

---

## 🗄️ Detailed Table Explanations

### 1. `chip_types`
- **Purpose:** Defines supported ESP32 board variants and flash limits.
- **Columns:**
  - `id` (`UUID`, PK, default `gen_random_uuid()`)
  - `name` (`VARCHAR(50)`, `UNIQUE`, `NOT NULL`) — Seeded defaults: `NodeMCU-32S`, `ESP32-s3`, `ESP32-S3-SuperMini`, `ESP32-C3`, `ESP32-C3-SuperMini`.
  - `description` (`TEXT`)
  - `flash_size` (`INTEGER`, added in V2) — Total flash memory in bytes (e.g., `4194304` = 4 MB). Used to reject oversized firmware uploads.
  - `created_at` (`TIMESTAMP`, `NOT NULL`, default `CURRENT_TIMESTAMP`)
- **Relationships:** Referenced by `devices`, `firmware_images`, and `pairing_sessions`.

### 2. `device_groups`
- **Purpose:** Logical groupings of devices for batch OTA deployments (includes auto-created groups matching each chip type plus user-created custom groups).
- **Columns:**
  - `id` (`UUID`, PK)
  - `name` (`VARCHAR(255)`, `UNIQUE`, `NOT NULL`)
  - `description` (`TEXT`)
  - `archived` (`BOOLEAN`, `NOT NULL`, default `FALSE`, added in V3) — Soft-archive flag; archived groups cannot receive new rollouts.
  - `created_at`, `updated_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_device_groups_archived`.
- **Relationships:** Many-to-Many with `devices` via `device_group_memberships`; Many-to-Many with `pairing_sessions` via `pairing_session_groups`; One-to-Many with `update_assignments`.

### 3. `device_group_memberships` *(Join Table — V2)*
- **Purpose:** Resolves the Many-to-Many relationship between `devices` and `device_groups`.
- **Columns:**
  - `device_id` (`UUID`, PK, FK → `devices.id` `ON DELETE CASCADE`)
  - `group_id` (`UUID`, PK, FK → `device_groups.id` `ON DELETE CASCADE`)
  - `created_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_device_group_memberships_device_id`, `idx_device_group_memberships_group_id`.

### 4. `devices`
- **Purpose:** Physical ESP32 nodes registered manually or claimed via pairing.
- **Columns:**
  - `id` (`UUID`, PK)
  - `name` (`VARCHAR(255)`, `NOT NULL`)
  - `chip_type_id` (`UUID`, FK → `chip_types.id`, `NOT NULL`)
  - `mac_address` (`VARCHAR(17)`, `UNIQUE`, `NOT NULL`, added in V2) — Format `XX:XX:XX:XX:XX:XX`.
  - `api_key` (`VARCHAR(255)`, `UNIQUE`, `NOT NULL`) — Secret token authenticating `/api/nodes/**` HTTP requests (`X-Device-Api-Key`) and inbound MQTT `progress`/`status` payloads.
  - `current_firmware_version` (`VARCHAR(100)`) — Updated from MQTT heartbeats and `SUCCESS` reports.
  - `status` (`VARCHAR(50)`, `NOT NULL`, default `'UNPAIRED'`) — Enum: `UNPAIRED`, `PAIRING`, `PAIRED`, `ACTIVE`, `INACTIVE`.
  - `archived` (`BOOLEAN`, `NOT NULL`, default `FALSE`, added in V3) — Soft-archive flag; excluded from group rollouts and new assignments.
  - `last_seen_at` (`TIMESTAMP`) — Updated on firmware download and inbound MQTT `status`/`progress`.
  - `created_at`, `updated_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_devices_api_key`, `idx_devices_chip_type_id`, `idx_devices_archived`.

### 5. `firmware_images`
- **Purpose:** Metadata for compiled `.bin` firmware binaries stored on disk under `app.firmware.storage-path`.
- **Columns:**
  - `id` (`UUID`, PK)
  - `version` (`VARCHAR(100)`, `NOT NULL`)
  - `chip_type_id` (`UUID`, FK → `chip_types.id`, `NOT NULL`)
  - `file_name` (`VARCHAR(255)`) — Original uploaded filename.
  - `file_path` (`VARCHAR(500)`) — Stored path on server disk.
  - `file_size` (`BIGINT`) — Exact binary size in bytes.
  - `checksum` (`VARCHAR(64)`) — SHA-256 hex digest computed during upload.
  - `signature` (`TEXT`, **`NOT NULL`**, enforced in V2) — Mandatory firmware signature (checked for presence on backend and matched on ESP32; real RSA/ECDSA verification planned in Stage 32).
  - `is_generic` (`BOOLEAN`, `NOT NULL`, default `FALSE`)
  - `description` (`TEXT`)
  - `archived` (`BOOLEAN`, `NOT NULL`, default `FALSE`, added in V3) — Soft-archive flag; binary deleted from disk while metadata stays for audit history.
  - `created_at`, `updated_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_firmware_chip_type_id`, `idx_firmware_images_archived`.

### 6. `update_assignments`
- **Purpose:** Represents a scheduled OTA rollout targeting either a single device or a device group.
- **Columns:**
  - `id` (`UUID`, PK)
  - `device_id` (`UUID`, FK → `devices.id`, nullable) — Set for individual rollouts.
  - `group_id` (`UUID`, FK → `device_groups.id`, nullable) — Set for group rollouts.
  - `firmware_id` (`UUID`, FK → `firmware_images.id`, `NOT NULL`)
  - `status` (`VARCHAR(50)`, `NOT NULL`, default `'PENDING'`) — Enum: `PENDING`, `IN_PROGRESS`, `COMPLETED`, `PARTIALLY_COMPLETED`, `FAILED`, `ROLLED_BACK`, `CANCELLED`.
  - `created_at`, `updated_at` (`TIMESTAMP`, `NOT NULL`)
- **Constraints:** `at_least_one_target CHECK (device_id IS NOT NULL OR group_id IS NOT NULL)` in DB; service layer (`CreateUpdateAssignmentRequest`) strictly enforces `deviceId` **XOR** `groupId`.
- **Indexes:** `idx_update_assignments_device_id`, `idx_update_assignments_group_id`.

### 7. `update_assignment_targets` *(V3)*
- **Purpose:** Freezes the exact set of expected target devices at the moment an assignment is created. Prevents group membership drift mid-rollout from distorting success/failure counts or `PARTIALLY_COMPLETED` reporting.
- **Columns:**
  - `id` (`UUID`, PK)
  - `assignment_id` (`UUID`, FK → `update_assignments.id` `ON DELETE CASCADE`, `NOT NULL`)
  - `device_id` (`UUID`, FK → `devices.id`, `NOT NULL`)
  - `chip_type_name` (`VARCHAR(100)`, `NOT NULL`) — Snapshot of board name so reports remain readable even if entities are later archived.
  - `last_reported_status` (`VARCHAR(50)`) — Latest status reported by this device for this assignment.
  - `created_at` (`TIMESTAMP`, `NOT NULL`)
- **Constraints:** `uk_update_assignment_targets_assignment_device UNIQUE (assignment_id, device_id)`.
- **Indexes:** `idx_update_assignment_targets_assignment_id`, `idx_update_assignment_targets_device_id`.

### 8. `update_history`
- **Purpose:** Permanent audit log recording each OTA progression step and outcome reported by a device.
- **Columns:**
  - `id` (`UUID`, PK)
  - `device_id` (`UUID`, FK → `devices.id`, `NOT NULL`)
  - `assignment_id` (`UUID`, FK → `update_assignments.id`, nullable)
  - `firmware_id` (`UUID`, FK → `firmware_images.id`, `NOT NULL`)
  - `previous_version` (`VARCHAR(100)`)
  - `new_version` (`VARCHAR(100)`)
  - `status` (`VARCHAR(50)`, `NOT NULL`, default `'STARTED'`) — Enum: `STARTED`, `DOWNLOADING`, `DOWNLOADED`, `APPLYING`, `SUCCESS`, `FAILED`, `ROLLED_BACK`.
  - `error_message` (`TEXT`)
  - `started_at` (`TIMESTAMP`, `NOT NULL`, default `CURRENT_TIMESTAMP`)
  - `completed_at` (`TIMESTAMP`)
  - `created_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_update_history_device_id`.

### 9. `pairing_sessions` *(V4)*
- **Purpose:** Stores short-lived pairing sessions generated by an admin/CLI and claimed by a new ESP32 node to receive its permanent `deviceId`, `apiKey`, and MQTT broker coordinates.
- **Columns:**
  - `id` (`UUID`, PK)
  - `temp_id` (`VARCHAR(16)`, `UNIQUE`, `NOT NULL`) — 8-character uppercase alphanumeric code (`A-Z`, `0-9` only, no special characters).
  - `device_name` (`VARCHAR(255)`, `NOT NULL`) — Planned name for the device once claimed.
  - `chip_type_id` (`UUID`, FK → `chip_types.id`, `NOT NULL`)
  - `status` (`VARCHAR(20)`, `NOT NULL`) — Enum: `PENDING`, `CLAIMED`, `EXPIRED`, `CANCELLED`.
  - `device_id` (`UUID`, FK → `devices.id`, nullable) — Populated when claimed.
  - `claimed_mac_address` (`VARCHAR(17)`, nullable) — MAC submitted by the claiming node.
  - `expires_at` (`TIMESTAMP`, `NOT NULL`) — Expiration timestamp (default 10 min TTL; API accepts 1–60 min).
  - `claimed_at` (`TIMESTAMP`, nullable)
  - `created_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_pairing_sessions_temp_id`, `idx_pairing_sessions_status`, `idx_pairing_sessions_expires_at`.

### 10. `pairing_session_groups` *(Join Table — V4)*
- **Purpose:** Links a `pairing_sessions` row to any additional `device_groups` the new device should be enrolled into upon claim (the matching board group is auto-enrolled by `PairingService`).
- **Columns:**
  - `pairing_session_id` (`UUID`, PK, FK → `pairing_sessions.id` `ON DELETE CASCADE`)
  - `group_id` (`UUID`, PK, FK → `device_groups.id` `ON DELETE CASCADE`)

### 11. `admin_users` *(V5)*
- **Purpose:** Stores admin accounts for session-based REST and WebSocket authentication (`JSESSIONID` cookie + `XSRF-TOKEN` CSRF protection).
- **Columns:**
  - `id` (`UUID`, PK)
  - `username` (`VARCHAR(100)`, `UNIQUE`, `NOT NULL`) — Default seeded from `ADMIN_USERNAME` (dev fallback: `admin`).
  - `password_hash` (`VARCHAR(255)`, `NOT NULL`) — BCrypt-hashed password (dev fallback seeded from `ADMIN_PASSWORD` / `admin123`).
  - `role` (`VARCHAR(50)`, `NOT NULL`, default `'ADMIN'`)
  - `enabled` (`BOOLEAN`, `NOT NULL`, default `TRUE`)
  - `created_at` (`TIMESTAMP`, `NOT NULL`)
- **Indexes:** `idx_admin_users_username`.

---

## 🔒 Key Constraints, Integrity Rules & Status Enums

### Integrity & Safety Rules
1. **Mandatory Firmware Signature:** `firmware_images.signature` is `NOT NULL` at both DB and JPA layers.
2. **Flash Size Validation:** `chip_types.flash_size` is checked in `FirmwareService.uploadFirmware()` so binaries larger than the target board's flash cannot be uploaded.
3. **Soft Archiving vs Hard Deletes (V3):** `archived` flags on `devices`, `device_groups`, and `firmware_images` preserve referential integrity for `update_history` and `update_assignment_targets`. *(Note: Stage 35 tracks making `archived` filtering consistent across all CRUD services.)*
4. **Frozen Rollout Expectations (V3):** `update_assignment_targets` captures the expected device set (and `chip_type_name`) at creation time with a unique `(assignment_id, device_id)` constraint.
5. **Pairing Code Uniqueness (V4):** `pairing_sessions.temp_id` is unique; claiming with a MAC address already present in `devices` returns `409 Conflict`.
6. **Admin Auth (V5):** `admin_users.password_hash` stores BCrypt hashes only (never plaintext).
7. **Target XOR:** DB enforces `device_id IS NOT NULL OR group_id IS NOT NULL`; backend DTO validation strictly enforces **exactly one** of `deviceId` or `groupId`.
8. **Unique Keys:** `chip_types.name`, `device_groups.name`, `devices.mac_address`, `devices.api_key`, `update_assignment_targets (assignment_id, device_id)`, `pairing_sessions.temp_id`, `admin_users.username`. *(Version uniqueness per `chip_type_id` is enforced at the service layer in `FirmwareService`.)*

### Note on Spring Security Tables
Session state (`JSESSIONID`) and CSRF tokens (`XSRF-TOKEN` cookie) are **not** stored in PostgreSQL tables — Spring Boot stores HTTP sessions in memory (24h timeout) and CSRF tokens in `CookieCsrfTokenRepository`.
