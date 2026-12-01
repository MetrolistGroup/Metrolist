ALTER TABLE google_drive_sessions
    ADD COLUMN refresh_token_iv BYTEA,
    ADD COLUMN refresh_token_ciphertext BYTEA;
