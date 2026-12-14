-- WS-1: opening stock of a company that has just signed up is imported from one CSV/XLSX without a connection.
-- Only an applied import leaves a job: kind OPENING_STOCK, connection_id NULL, the report in result_json.
-- Forward-only; every existing job keeps its connection and kind.
ALTER TABLE import_jobs ALTER COLUMN connection_id DROP NOT NULL;
ALTER TABLE import_jobs ADD COLUMN result_json TEXT;
-- Who started the job (e-mail of the caller, else the user id); NULL for jobs older than this migration.
ALTER TABLE import_jobs ADD COLUMN created_by VARCHAR(320);
ALTER TABLE import_jobs DROP CONSTRAINT IF EXISTS ck_import_jobs_kind;
ALTER TABLE import_jobs ADD CONSTRAINT ck_import_jobs_kind
    CHECK (kind IN ('OFFERS', 'RECEIPTS', 'ORDERS', 'PRICE', 'LOCATION', 'OPENING_STOCK'));
ALTER TABLE import_jobs ADD CONSTRAINT ck_import_jobs_connection
    CHECK (kind = 'OPENING_STOCK' OR connection_id IS NOT NULL);
