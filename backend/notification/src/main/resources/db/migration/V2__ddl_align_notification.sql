-- BL-15 / F-23: align notification schema with vault note 07 §10a (see docs/contracts/ddl-reconciliation.md).
-- §10a.1: index on the FK column (ON DELETE SET NULL scans email_outbox per deleted notification).
CREATE INDEX IF NOT EXISTS ix_email_outbox_notification ON email_outbox (notification_id) WHERE notification_id IS NOT NULL;
