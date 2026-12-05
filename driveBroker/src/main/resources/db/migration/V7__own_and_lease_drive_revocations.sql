ALTER TABLE google_drive_revocations
    ADD COLUMN operation_id UUID,
    ADD COLUMN lease_expires_at TIMESTAMPTZ;

UPDATE google_drive_revocations
SET operation_id = gen_random_uuid(),
    lease_expires_at = started_at + INTERVAL '30 seconds'
WHERE finished_at IS NULL;
