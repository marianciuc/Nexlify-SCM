-- Per-company, per-prefix, per-month counters for human document numbers (PZ/2026/11/0001, MM/…, UM/…).
CREATE TABLE document_counters (
    company_id  UUID        NOT NULL,
    prefix      VARCHAR(8)  NOT NULL,
    period      VARCHAR(7)  NOT NULL,   -- YYYY/MM
    last_value  INT         NOT NULL,
    PRIMARY KEY (company_id, prefix, period)
);
