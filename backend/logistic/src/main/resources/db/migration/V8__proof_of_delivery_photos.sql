-- Proof-of-Delivery photos (vault 10 §8 "PoD хранится в БД", note 38 §8 logistics.proofs_of_delivery, A05: signature
-- and size are checked, A04: personal data — photos are deleted after the retention period).
-- trip_stops.pod keeps the JSON summary (podId, signer, photo count); the bytes live here, behind the PodPhotoStore
-- port so that an object store (S3 / MinIO) can replace the table without touching the API.
CREATE TABLE proof_of_delivery_photos (
    id           UUID PRIMARY KEY,
    stop_id      UUID         NOT NULL REFERENCES trip_stops (id) ON DELETE CASCADE,
    trip_id      UUID         NOT NULL REFERENCES trips (id) ON DELETE CASCADE,
    seq          INT          NOT NULL CHECK (seq > 0),
    content_type VARCHAR(32)  NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
    size_bytes   INT          NOT NULL CHECK (size_bytes > 0),
    sha256       VARCHAR(64)  NOT NULL,
    file_name    VARCHAR(128),
    content      BYTEA        NOT NULL,
    uploaded_by  UUID         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_pod_photos_stop_seq UNIQUE (stop_id, seq)
);
CREATE INDEX ix_pod_photos_stop ON proof_of_delivery_photos (stop_id);
CREATE INDEX ix_pod_photos_created ON proof_of_delivery_photos (created_at);
