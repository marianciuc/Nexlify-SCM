-- WS-0 plans and modules: local projection of CompanyEntitlementsChanged (user-events, producer users).
-- A company without a row is on START (no API feature).
CREATE TABLE company_entitlements
(
    company_id              UUID PRIMARY KEY,
    plan                    VARCHAR(32)  NOT NULL,
    modules                 VARCHAR(255) NOT NULL DEFAULT '',
    features                VARCHAR(255) NOT NULL DEFAULT '',
    max_warehouses          INT,
    max_users               INT,
    max_documents_per_month INT,
    version                 BIGINT       NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL
);

-- Companies that already own connections keep them (users puts them on MAGAZYN_PRO + MARKET): version 0, so their
-- first CompanyEntitlementsChanged replaces the row.
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT DISTINCT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL::int, 10, NULL::int, 0, now()
FROM connections
ON CONFLICT (company_id) DO NOTHING;
