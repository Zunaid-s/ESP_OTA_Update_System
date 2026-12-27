-- V3: Archive flags and assignment target snapshots
--
-- Archive flags replace hard deletes with a soft archive, so permanent update
-- history keeps valid references to the device and firmware it describes.
--
-- update_assignment_targets freezes which devices a rollout expected to update at
-- the moment it was created. Group membership can drift mid-rollout, so without a
-- snapshot a device removed during a rollout would vanish from the failed list and
-- a device that joined afterwards would be wrongly counted as unable to update.

-- 1. Archive flags
ALTER TABLE devices ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE firmware_images ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE device_groups ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_devices_archived ON devices(archived);
CREATE INDEX idx_firmware_images_archived ON firmware_images(archived);
CREATE INDEX idx_device_groups_archived ON device_groups(archived);

COMMENT ON COLUMN devices.archived IS 'Soft archive; excluded from group rollouts and cannot receive new assignments';
COMMENT ON COLUMN firmware_images.archived IS 'Soft archive; binary removed from disk, metadata kept for history audit';
COMMENT ON COLUMN device_groups.archived IS 'Soft archive; cannot receive new rollouts';

-- 2. Frozen expected-device set for each assignment
CREATE TABLE update_assignment_targets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    assignment_id UUID NOT NULL REFERENCES update_assignments(id) ON DELETE CASCADE,
    device_id UUID NOT NULL REFERENCES devices(id),
    chip_type_name VARCHAR(100) NOT NULL,
    last_reported_status VARCHAR(50),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_update_assignment_targets_assignment_device UNIQUE (assignment_id, device_id)
);

CREATE INDEX idx_update_assignment_targets_assignment_id ON update_assignment_targets(assignment_id);
CREATE INDEX idx_update_assignment_targets_device_id ON update_assignment_targets(device_id);

COMMENT ON TABLE update_assignment_targets IS 'Devices a rollout expected to update, frozen at creation time';
COMMENT ON COLUMN update_assignment_targets.chip_type_name IS 'Board name copied from the device, so the list stays readable after archiving';
COMMENT ON COLUMN update_assignment_targets.last_reported_status IS 'Latest outcome this device reported for this rollout';
