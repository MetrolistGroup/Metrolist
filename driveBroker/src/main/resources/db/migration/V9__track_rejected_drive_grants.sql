CREATE TABLE google_drive_rejected_grants (
    google_subject TEXT NOT NULL,
    oauth_client_id TEXT NOT NULL,
    refresh_token_hash BYTEA NOT NULL,
    rejected_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (google_subject, oauth_client_id, refresh_token_hash)
);
