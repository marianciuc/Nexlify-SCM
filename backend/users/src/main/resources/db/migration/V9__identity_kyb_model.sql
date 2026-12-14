-- Identity + KYB model used by the frontend contract (docs/contracts/frontend-api-map.md §2, vault 32/37/03).
-- Forward-only on top of V1..V8 (which were never applied to a meaningful database).

-- ---------------------------------------------------------------------------------------------- companies
ALTER TABLE companies ALTER COLUMN organization_type DROP NOT NULL;
ALTER TABLE companies DROP CONSTRAINT IF EXISTS companies_email_key;

ALTER TABLE companies
    ADD COLUMN regon                  VARCHAR(14),
    ADD COLUMN krs                    VARCHAR(10),
    ADD COLUMN legal_form             VARCHAR(60),
    ADD COLUMN street                 VARCHAR(255),
    ADD COLUMN postal_code            VARCHAR(10),
    ADD COLUMN city                   VARCHAR(100),
    ADD COLUMN invoice_email          VARCHAR(255),
    ADD COLUMN ksef                   BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN capabilities           VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN requested_capabilities VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN kyb_tier               VARCHAR(6),
    ADD COLUMN verified_at            TIMESTAMPTZ,
    ADD COLUMN reverify_at            DATE,
    ADD COLUMN reverification_due_at  TIMESTAMPTZ,
    ADD COLUMN rejection_reason       TEXT,
    ADD COLUMN eu_trade               BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN bank_iban              VARCHAR(34),
    ADD COLUMN bank_name              VARCHAR(255),
    ADD COLUMN bank_whitelist         VARCHAR(10),
    ADD COLUMN blocked                BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN block_reason           VARCHAR(32),
    ADD COLUMN block_note             TEXT,
    ADD COLUMN blocked_at             TIMESTAMPTZ,
    ADD COLUMN blocked_by             VARCHAR(255),
    ADD COLUMN buyer_tier             CHAR(1),
    ADD COLUMN buyer_score            INT,
    ADD COLUMN seller_score           INT,
    ADD COLUMN version                BIGINT      NOT NULL DEFAULT 0;

ALTER TABLE companies
    ADD CONSTRAINT chk_companies_verification_status CHECK (verification_status IN
        ('NOT_VERIFIED', 'PENDING', 'VERIFIED', 'REJECTED', 'REVERIFICATION_DUE')),
    ADD CONSTRAINT chk_companies_kyb_tier CHECK (kyb_tier IS NULL OR kyb_tier IN ('LOW', 'MEDIUM', 'HIGH')),
    ADD CONSTRAINT chk_companies_buyer_tier CHECK (buyer_tier IS NULL OR buyer_tier IN ('A', 'B', 'C', 'D'));

CREATE INDEX IF NOT EXISTS ix_companies_reverify ON companies (reverify_at) WHERE verification_status = 'VERIFIED';

-- ------------------------------------------------------------------------------------------------- users
ALTER TABLE users ALTER COLUMN first_name DROP NOT NULL;
ALTER TABLE users ALTER COLUMN last_name DROP NOT NULL;
ALTER TABLE users ALTER COLUMN account_status SET DEFAULT 'ACTIVE';
ALTER TABLE users
    ADD COLUMN password_hash     VARCHAR(100),
    ADD COLUMN roles             VARCHAR(255) NOT NULL DEFAULT '',
    ADD COLUMN owner             BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN gender            CHAR(1),
    ADD COLUMN warehouse_id      VARCHAR(64),
    ADD COLUMN invite_token      VARCHAR(80),
    ADD COLUMN invite_expires_at TIMESTAMPTZ,
    ADD COLUMN invited_by        VARCHAR(255),
    ADD COLUMN last_login_at     TIMESTAMPTZ,
    ADD COLUMN version           BIGINT       NOT NULL DEFAULT 0;
ALTER TABLE users
    ADD CONSTRAINT chk_users_account_status CHECK (account_status IN ('ACTIVE', 'INVITED', 'DEACTIVATED')),
    ADD CONSTRAINT chk_users_gender CHECK (gender IS NULL OR gender IN ('f', 'm'));
CREATE UNIQUE INDEX IF NOT EXISTS ux_users_invite_token ON users (invite_token) WHERE invite_token IS NOT NULL;

-- ------------------------------------------------------------------------------------- company_locations
ALTER TABLE company_locations ALTER COLUMN location_type DROP NOT NULL;
ALTER TABLE company_locations ALTER COLUMN building_number DROP NOT NULL;
ALTER TABLE company_locations
    ADD COLUMN contact          VARCHAR(255),
    ADD COLUMN receiving_window VARCHAR(40),
    ADD COLUMN lift_required    BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN version          BIGINT  NOT NULL DEFAULT 0;

-- ------------------------------------------------------------------------------------ verification cases
CREATE TABLE verification_cases
(
    id                     UUID PRIMARY KEY,
    company_id             UUID        NOT NULL REFERENCES companies (id),
    type                   VARCHAR(16) NOT NULL CHECK (type IN ('INITIAL', 'REVERIFICATION')),
    status                 VARCHAR(20) NOT NULL CHECK (status IN
        ('PENDING', 'NEEDS_INFO', 'VERIFIED', 'REJECTED', 'REVERIFICATION_DUE', 'BLOCKED')),
    requested_capabilities VARCHAR(32) NOT NULL,
    submitted_at           TIMESTAMPTZ NOT NULL,
    sla_due_at             TIMESTAMPTZ NOT NULL,
    applicant_email        VARCHAR(255),
    kyb_points             INT         NOT NULL DEFAULT 0,
    kyb_tier               VARCHAR(6)  NOT NULL DEFAULT 'LOW',
    -- JSON documents (serialised by the service): registry checks, risk factors, representatives
    registries_json        TEXT        NOT NULL DEFAULT '[]',
    risk_factors_json      TEXT        NOT NULL DEFAULT '[]',
    representatives        TEXT        NOT NULL DEFAULT '',
    blocking_flag_code     VARCHAR(40),
    blocking_flag_detail   TEXT,
    decision_capabilities  VARCHAR(32),
    decision_tier          VARCHAR(6),
    decision_reverify_at   DATE,
    decision_note          TEXT,
    decided_at             TIMESTAMPTZ,
    decided_by             UUID,
    rejection_reason       VARCHAR(32),
    rejection_message      TEXT,
    info_documents         VARCHAR(255),
    info_message           TEXT,
    info_due_at            TIMESTAMPTZ,
    version                BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX ix_cases_company ON verification_cases (company_id, submitted_at DESC);
CREATE INDEX ix_cases_queue ON verification_cases (status, submitted_at);

-- ------------------------------------------------------------------------------------- company documents
-- The UI uploads JSON metadata only (fileName, sizeBytes); binary upload is deferred (map §14.10).
CREATE TABLE company_documents
(
    id         UUID PRIMARY KEY,
    company_id UUID        NOT NULL REFERENCES companies (id),
    case_id    UUID REFERENCES verification_cases (id),
    type       VARCHAR(24) NOT NULL CHECK (type IN ('KRS_EXTRACT', 'NIP_REGON', 'POWER_OF_ATTORNEY', 'BANK_CONFIRMATION')),
    status     VARCHAR(10) NOT NULL CHECK (status IN ('UPLOADED', 'ACCEPTED', 'REJECTED')),
    file_name  VARCHAR(200),
    size_bytes BIGINT CHECK (size_bytes IS NULL OR size_bytes <= 10485760),
    note       TEXT,
    added_at   TIMESTAMPTZ NOT NULL,
    UNIQUE (company_id, type)
);

-- --------------------------------------------------------------------------------- company KYB history
CREATE TABLE kyb_events
(
    id           UUID PRIMARY KEY,
    company_id   UUID        NOT NULL REFERENCES companies (id),
    kind         VARCHAR(32) NOT NULL,
    at           TIMESTAMPTZ NOT NULL,
    actor        VARCHAR(255),
    capabilities VARCHAR(32),
    due_at       TIMESTAMPTZ,
    open         BOOLEAN,
    note         TEXT
);
CREATE INDEX ix_kyb_events_company ON kyb_events (company_id, at DESC);

-- ------------------------------------------------------------------------------------------ audit log
CREATE TABLE audit_entries
(
    id             UUID PRIMARY KEY,
    at             TIMESTAMPTZ  NOT NULL,
    actor          VARCHAR(255) NOT NULL,
    role           VARCHAR(8),
    action         VARCHAR(64)  NOT NULL,
    object         VARCHAR(255) NOT NULL,
    correlation_id VARCHAR(64)  NOT NULL
);
CREATE INDEX ix_audit_at ON audit_entries (at DESC);
