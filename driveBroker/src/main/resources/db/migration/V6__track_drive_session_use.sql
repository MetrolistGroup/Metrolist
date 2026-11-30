ALTER TABLE google_drive_sessions ADD COLUMN last_used_at TIMESTAMPTZ;

UPDATE google_drive_sessions SET last_used_at = created_at;
