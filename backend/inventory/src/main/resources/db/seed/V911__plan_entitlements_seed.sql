-- WS-0: every demo company on MAGAZYN_PRO + MARKET, as users R__users_demo_seed does (on a fresh database V12 runs
-- before the V900+ seeds, so it finds no warehouses or offers). version 0: the first CompanyEntitlementsChanged wins.
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT id::uuid, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL, 10, NULL, 0, now()
FROM (VALUES ('00000000-0000-0000-0000-000000000001'), ('00000000-0000-0000-0000-000000000010'),
             ('00000000-0000-0000-0000-000000000020'), ('00000000-0000-0000-0000-000000000030'),
             ('00000000-0000-0000-0000-000000000040'), ('00000000-0000-0000-0000-000000000050'),
             ('00000000-0000-0000-0000-000000000060')) demo (id)
ON CONFLICT (company_id) DO NOTHING;

-- Any other company the seeds gave warehouses or offers to (same rule as V12).
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL, 10, NULL, 0, now()
FROM (SELECT owner_company_id AS company_id FROM warehouses
      UNION
      SELECT seller_company_id FROM offers) existing
ON CONFLICT (company_id) DO NOTHING;
