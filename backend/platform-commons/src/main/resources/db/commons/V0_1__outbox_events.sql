-- platform-commons: transactional outbox (vault note 06 §5). Schema-agnostic: runs in the service schema
-- (spring.flyway.default-schema). Add `classpath:db/commons` to spring.flyway.locations.
CREATE TABLE IF NOT EXISTS outbox_events (
    id             UUID         PRIMARY KEY,                       -- = envelope eventId
    seq            BIGINT       GENERATED ALWAYS AS IDENTITY,       -- publish order (created_at is per-transaction)
    aggregate_type VARCHAR(64)  NOT NULL,
    aggregate_id   UUID         NOT NULL,
    topic          VARCHAR(128) NOT NULL,
    message_key    VARCHAR(128) NOT NULL,
    event_type     VARCHAR(128) NOT NULL,
    tenant_id      UUID,
    payload        JSONB        NOT NULL,                           -- full envelope
    status         VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    attempts       INT          NOT NULL DEFAULT 0,
    last_error     TEXT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at        TIMESTAMPTZ,
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS ix_outbox_events_pending ON outbox_events (seq) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS ix_outbox_events_sent_at ON outbox_events (sent_at) WHERE status = 'SENT';
