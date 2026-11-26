-- Notification service schema (vault note 12 §7). Runs in schema `notification` (search_path from currentSchema).

CREATE TABLE notifications (
    id                   UUID PRIMARY KEY,
    recipient_user_id    UUID         NOT NULL,
    recipient_company_id UUID,
    type                 VARCHAR(16)  NOT NULL CHECK (type IN ('ORDER', 'STOCK', 'LOGISTICS', 'PAYMENT', 'RFQ', 'ALERT')),
    category             VARCHAR(16)  NOT NULL CHECK (category IN ('orders', 'invoices', 'rfq', 'risk', 'platform')),
    title                VARCHAR(255) NOT NULL,
    message              TEXT         NOT NULL,
    reference_id         VARCHAR(128),
    href                 VARCHAR(255),
    source               VARCHAR(64),
    template             VARCHAR(64),
    source_event_id      UUID,
    read_at              TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_event_recipient UNIQUE (source_event_id, recipient_user_id)
);
CREATE INDEX ix_notifications_recipient ON notifications (recipient_user_id, created_at DESC);
CREATE INDEX ix_notifications_unread ON notifications (recipient_user_id) WHERE read_at IS NULL;

-- Local projection of people who can receive notifications (user-events + self-registration on each request).
CREATE TABLE recipients (
    user_id      UUID PRIMARY KEY,
    company_id   UUID,
    email        VARCHAR(255),
    roles        VARCHAR(512) NOT NULL DEFAULT '',
    locale       VARCHAR(5)   NOT NULL DEFAULT 'pl',
    active       BOOLEAN      NOT NULL DEFAULT TRUE,
    last_seen_at TIMESTAMPTZ
);
CREATE INDEX ix_recipients_company ON recipients (company_id);

-- NotificationPreferences (frontend account/types.ts) serialized as JSON text.
CREATE TABLE notification_preferences (
    user_id    UUID PRIMARY KEY,
    body       TEXT        NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE email_outbox (
    id              UUID PRIMARY KEY,
    notification_id UUID REFERENCES notifications (id) ON DELETE SET NULL,
    to_email        VARCHAR(255) NOT NULL,
    subject         VARCHAR(255) NOT NULL,
    body            TEXT         NOT NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts        INT          NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ,
    last_error      VARCHAR(512),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_email_outbox_pending ON email_outbox (next_attempt_at) WHERE status = 'PENDING';
