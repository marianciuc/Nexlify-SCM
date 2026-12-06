-- WS-0 plans and modules: every company has one subscription (plan + modules, CSV). users owns it and publishes the
-- computed entitlements as CompanyEntitlementsChanged (user-events). `version` grows with every change;
-- EntitlementsPublisher sends the event for rows with published_version < version.
CREATE TABLE company_subscriptions
(
    company_id        UUID PRIMARY KEY REFERENCES companies (id),
    plan              VARCHAR(32)  NOT NULL,
    modules           VARCHAR(255) NOT NULL DEFAULT '',
    changed_at        TIMESTAMPTZ  NOT NULL,
    changed_by        VARCHAR(255),
    published_version BIGINT       NOT NULL DEFAULT 0,
    version           BIGINT       NOT NULL DEFAULT 1
);

CREATE TABLE company_subscription_history
(
    id           UUID PRIMARY KEY,
    company_id   UUID         NOT NULL REFERENCES companies (id),
    from_plan    VARCHAR(32),
    to_plan      VARCHAR(32)  NOT NULL,
    from_modules VARCHAR(255),
    to_modules   VARCHAR(255) NOT NULL,
    changed_at   TIMESTAMPTZ  NOT NULL,
    changed_by   VARCHAR(255)
);
CREATE INDEX ix_company_subscription_history_company ON company_subscription_history (company_id, changed_at DESC);

-- Companies that existed before plans keep everything they had: MAGAZYN_PRO + MARKET. Unpublished (version 1 >
-- published_version 0), so the publisher sends their first CompanyEntitlementsChanged.
INSERT INTO company_subscriptions (company_id, plan, modules, changed_at, changed_by, published_version, version)
SELECT id, 'MAGAZYN_PRO', 'MARKET', now(), 'migration', 0, 1
FROM companies;
