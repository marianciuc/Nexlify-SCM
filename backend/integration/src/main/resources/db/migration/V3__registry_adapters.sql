-- KYB registry adapters (note 37 §9, note 24 §5.5, WP-32 / BL-54). One check per verification case
-- (Idempotency-Key = caseId; a recheck re-runs the same row), plus the 24 h cache of registry answers.
CREATE TABLE registry_checks
(
    id             UUID PRIMARY KEY,
    case_id        UUID        NOT NULL UNIQUE,
    company_id     UUID        NOT NULL,
    nip            CHAR(10)    NOT NULL,
    iban           VARCHAR(34),
    eu_trade       BOOLEAN     NOT NULL DEFAULT FALSE,
    purpose        VARCHAR(16) NOT NULL DEFAULT 'VERIFICATION'
        CHECK (purpose IN ('VERIFICATION', 'RECHECK', 'MONITORING', 'BANK_CHANGE')),
    refresh        BOOLEAN     NOT NULL DEFAULT FALSE,
    status         VARCHAR(10) NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'PARTIAL')),
    mode           VARCHAR(4)  CHECK (mode IN ('MOCK', 'LIVE')),
    results        TEXT,
    run_token      UUID        NOT NULL,
    runs           INT         NOT NULL DEFAULT 1,
    correlation_id UUID,
    requested_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at   TIMESTAMPTZ
);
CREATE INDEX ix_registry_checks_running ON registry_checks (started_at) WHERE status = 'RUNNING';
CREATE INDEX ix_registry_checks_company ON registry_checks (company_id, requested_at DESC);

-- Only FOUND / NOT_FOUND answers are cached; UNAVAILABLE never (a recheck must really retry).
CREATE TABLE registry_cache
(
    registry   VARCHAR(16) NOT NULL,
    cache_key  VARCHAR(64) NOT NULL,
    status     VARCHAR(10) NOT NULL CHECK (status IN ('FOUND', 'NOT_FOUND')),
    mode       VARCHAR(4)  NOT NULL,
    record     TEXT,
    fetched_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (registry, cache_key)
);
