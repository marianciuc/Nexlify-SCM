-- BL-15 / F-23: align integration schema with vault note 07 §10a (see docs/contracts/ddl-reconciliation.md).
-- Forward-only. On the local DB it runs out of order after the V900_x seeds (profile `local` has out-of-order).

-- §10a.2: closed value lists (ImportDtos / ExportDtos @Pattern, ExportService writes READY synchronously).
ALTER TABLE import_jobs ADD CONSTRAINT ck_import_jobs_kind CHECK (kind IN ('OFFERS', 'RECEIPTS', 'ORDERS'));
ALTER TABLE export_jobs ADD CONSTRAINT ck_export_jobs_kind CHECK (kind IN ('INVOICES', 'ORDERS', 'STOCK'));
ALTER TABLE export_jobs ADD CONSTRAINT ck_export_jobs_status CHECK (status IN ('READY'));

-- §10a.1: indexes on FK columns (the existing indexes on these columns are partial and do not cover FK checks).
CREATE INDEX IF NOT EXISTS ix_import_jobs_connection ON import_jobs (connection_id);
CREATE INDEX IF NOT EXISTS ix_deliveries_webhook ON webhook_deliveries (webhook_id, created_at DESC);
