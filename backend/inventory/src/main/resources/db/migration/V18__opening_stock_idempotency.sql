-- Opening-stock import: one row per applied run, written in the transaction that posts its documents.
-- A repeated apply with a known key returns report_json without writing anything.
CREATE TABLE opening_stock_runs
(
    company_id      UUID         NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL, -- SHA-256 of the canonical request rows: the same key with another file is a 409
    report_json     TEXT         NOT NULL,
    created_by      VARCHAR(64)  NOT NULL, -- user id of the caller, as stock_documents.posted_by
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, idempotency_key)
);
