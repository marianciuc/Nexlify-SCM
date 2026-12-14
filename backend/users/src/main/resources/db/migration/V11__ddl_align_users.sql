-- BL-15 / F-23: align user schema with vault note 07 §1, §2, §10a (see docs/contracts/ddl-reconciliation.md).
-- Forward-only; every change was checked against the local demo data first.

-- §2: companies.organization_type and companies.credit_limit / credit_used are superseded by capabilities and by
-- credit_limits (single source). No entity, seed or query reads them; in the demo data they are NULL / 0.
DROP INDEX IF EXISTS idx_companies_org_type;
ALTER TABLE companies DROP COLUMN IF EXISTS organization_type;
ALTER TABLE companies DROP COLUMN IF EXISTS credit_limit;
ALTER TABLE companies DROP COLUMN IF EXISTS credit_used;

-- §2 chk_caps: capabilities are a CSV string in code (not VARCHAR[]), so the subset rule is a regex.
ALTER TABLE companies ADD CONSTRAINT chk_companies_capabilities
    CHECK (capabilities ~ '^((BUY|SELL|PLATFORM|CARRY)(,(BUY|SELL|PLATFORM|CARRY))*)?$');
ALTER TABLE companies ADD CONSTRAINT chk_companies_requested_capabilities
    CHECK (requested_capabilities ~ '^((BUY|SELL|PLATFORM|CARRY)(,(BUY|SELL|PLATFORM|CARRY))*)?$');

-- §1 money: NUMERIC(15,2) (precision widening only, no rewrite).
ALTER TABLE credit_limits ALTER COLUMN credit_limit TYPE NUMERIC(15, 2);
ALTER TABLE credit_limits ALTER COLUMN credit_used TYPE NUMERIC(15, 2);

-- §10a.1: every FK column has an index.
CREATE INDEX IF NOT EXISTS ix_company_documents_case ON company_documents (case_id);
CREATE INDEX IF NOT EXISTS ix_kyb_monitoring_company ON kyb_monitoring_checks (company_id, requested_at DESC);
