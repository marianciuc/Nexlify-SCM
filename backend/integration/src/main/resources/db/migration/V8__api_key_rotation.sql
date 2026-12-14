-- WS-0b: API keys as a way to log in. A rotation keeps the previous key valid for a short, explicit grace period.
-- The secret itself is never stored: only SHA-256 hashes (key_hash, previous_key_hash).
ALTER TABLE connections
    ADD COLUMN previous_key_hash       VARCHAR(64),
    ADD COLUMN previous_key_expires_at TIMESTAMPTZ,
    ADD COLUMN rotated_at              TIMESTAMPTZ;
CREATE UNIQUE INDEX ux_connections_previous_key_hash ON connections (previous_key_hash) WHERE previous_key_hash IS NOT NULL;
