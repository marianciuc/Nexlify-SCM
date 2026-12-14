-- Edition-2 notification routes (vault note 12 §2, §5).

-- Parties of a shipment from ShipmentPlanned: TransportDocumentIssued only carries trip/shipment ids.
CREATE TABLE shipment_parties (
    shipment_id       UUID PRIMARY KEY,
    trip_id           UUID        NOT NULL,
    shipment_number   VARCHAR(64),
    buyer_company_id  UUID,
    seller_company_id UUID,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_shipment_parties_trip ON shipment_parties (trip_id);

-- Digest e-mails (low-stock hourly, rebalance-proposal daily): one line per event and recipient; EmailDigestJob
-- turns the due lines of a recipient + template into one email_outbox row.
CREATE TABLE email_digest_items (
    id                UUID PRIMARY KEY,
    recipient_user_id UUID         NOT NULL,
    to_email          VARCHAR(255) NOT NULL,
    locale            VARCHAR(5)   NOT NULL DEFAULT 'pl',
    template          VARCHAR(64)  NOT NULL,
    title             VARCHAR(255) NOT NULL,
    line              TEXT         NOT NULL,
    href              VARCHAR(255),
    send_after        TIMESTAMPTZ  NOT NULL,
    sent_at           TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_email_digest_due ON email_digest_items (send_after) WHERE sent_at IS NULL;

-- KYB reminders are e-mails queued for later (next_attempt_at in the future); cancelling them looks up the template.
CREATE INDEX IF NOT EXISTS ix_notifications_company_template ON notifications (recipient_company_id, template);
