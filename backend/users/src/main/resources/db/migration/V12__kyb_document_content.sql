-- Vault 37 §3.1/§9/§10: KYB documents keep their bytes in the database (bytea + sha256, like PDFs in billing), the
-- type detected from the file signature (PDF/JPEG/PNG, not the extension) and every officer download is logged.
-- Forward-only. Rows uploaded before V12 carry metadata only (content NULL): they stay listed, a download answers
-- 404 DOCUMENT_CONTENT_MISSING and the company uploads the file again.
ALTER TABLE company_documents ADD COLUMN mime VARCHAR(40);
ALTER TABLE company_documents ADD COLUMN sha256 VARCHAR(64);
ALTER TABLE company_documents ADD COLUMN content BYTEA;
ALTER TABLE company_documents ADD CONSTRAINT chk_company_documents_mime
    CHECK (mime IS NULL OR mime IN ('application/pdf', 'image/jpeg', 'image/png'));
ALTER TABLE company_documents ADD CONSTRAINT chk_company_documents_content
    CHECK (content IS NULL OR (mime IS NOT NULL AND sha256 ~ '^[0-9a-f]{64}$' AND octet_length(content) = size_bytes));

CREATE TABLE document_access_log
(
    document_id UUID        NOT NULL,  -- no FK: the log outlives a deleted or replaced document
    user_id     UUID        NOT NULL,
    at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_document_access_log_document ON document_access_log (document_id, at DESC);
