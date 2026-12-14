-- WS-3 Task 12: one KSeF submission per invoice that is sent (plan decision 11, decided at issue). The job polls due
-- SENT / UPO_PENDING rows and sends due QUEUED rows (index state, next_attempt_at); the stored FA(3) document
-- (invoice_documents doc_kind 'XML') is sent as it is, the UPO is stored as doc_kind 'UPO'.
-- status_retries counts KSeF statuses 500/550 ("try again"): at most 3 such answers, then the invoice is REJECTED.
CREATE TABLE ksef_submissions (
    id               UUID          PRIMARY KEY,
    invoice_id       UUID          NOT NULL UNIQUE REFERENCES invoices (id),
    company_id       UUID          NOT NULL,
    state            VARCHAR(16)   NOT NULL,
    attempts         INT           NOT NULL DEFAULT 0,
    status_retries   INT           NOT NULL DEFAULT 0,
    first_attempt_at TIMESTAMPTZ,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    session_ref      VARCHAR(64),
    invoice_ref      VARCHAR(64),
    last_error_code  VARCHAR(64),
    last_error_text  VARCHAR(1024),
    created_at       TIMESTAMPTZ   NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL,
    version          BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_ksef_submission_state CHECK (state IN ('QUEUED', 'SENT', 'UPO_PENDING', 'DONE', 'FAILED')),
    CONSTRAINT chk_ksef_submission_attempts CHECK (attempts >= 0 AND status_retries >= 0)
);

CREATE INDEX idx_ksef_submissions_due ON ksef_submissions (state, next_attempt_at);
