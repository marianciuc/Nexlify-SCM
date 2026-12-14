-- BL-54: registry checks moved to the integration ACL (ADR-030, note 37 §4). A case now waits for the
-- integration-events / RegistryCheckCompleted event (checks RUNNING → COMPLETED | PARTIAL) and keeps the merged
-- canonical registry record it was scored on (decision rules, monitoring baseline).
ALTER TABLE verification_cases
    ADD COLUMN checks_status        VARCHAR(10) CHECK (checks_status IN ('RUNNING', 'COMPLETED', 'PARTIAL')),
    ADD COLUMN checks_rerun         BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN checks_requested_at  TIMESTAMPTZ,
    ADD COLUMN checks_dispatched_at TIMESTAMPTZ,
    ADD COLUMN checks_completed_at  TIMESTAMPTZ,
    ADD COLUMN registry_check_id    UUID,
    ADD COLUMN registry_mode        VARCHAR(4) CHECK (registry_mode IN ('MOCK', 'LIVE')),
    ADD COLUMN registry_record_json TEXT;
CREATE INDEX ix_cases_checks_running ON verification_cases (checks_requested_at) WHERE checks_status = 'RUNNING';

-- Monthly registry monitoring of VERIFIED companies (note 37 §6): one row per company and run.
CREATE TABLE kyb_monitoring_checks
(
    id                UUID PRIMARY KEY,
    company_id        UUID        NOT NULL REFERENCES companies (id),
    requested_at      TIMESTAMPTZ NOT NULL,
    dispatched_at     TIMESTAMPTZ,
    completed_at      TIMESTAMPTZ,
    registry_check_id UUID,
    outcome           VARCHAR(20) CHECK (outcome IN ('NO_CHANGE', 'REVERIFICATION_DUE', 'BLOCKED', 'SKIPPED')),
    changes           TEXT
);
CREATE INDEX ix_monitoring_open ON kyb_monitoring_checks (requested_at) WHERE completed_at IS NULL;
