-- WS-0 plans and modules: local projection of CompanyEntitlementsChanged (user-events, producer users) and the
-- monthly usage counters the plan limits are checked against. A company without a row is on START.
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

CREATE TABLE plan_usage
(
    company_id UUID    NOT NULL,
    period     CHAR(7) NOT NULL,
    documents  INT     NOT NULL DEFAULT 0,
    PRIMARY KEY (company_id, period)
);

-- Companies that already use inventory keep everything they had (users V13 puts them on MAGAZYN_PRO + MARKET):
-- version 0, so their first CompanyEntitlementsChanged replaces the row.
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL, 10, NULL, 0, now()
FROM (SELECT owner_company_id AS company_id FROM warehouses
      UNION
      SELECT seller_company_id FROM offers) existing
ON CONFLICT (company_id) DO NOTHING;
