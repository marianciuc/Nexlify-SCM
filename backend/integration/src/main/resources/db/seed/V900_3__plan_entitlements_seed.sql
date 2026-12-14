-- WS-0: every demo company on MAGAZYN_PRO + MARKET, as users R__users_demo_seed does (on a fresh database V6 runs
-- before the V900+ seeds, so it finds no connections). version 0: the first CompanyEntitlementsChanged wins.
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT id::uuid, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL::int, 10, NULL::int, 0, now()
FROM (VALUES ('00000000-0000-0000-0000-000000000001'), ('00000000-0000-0000-0000-000000000010'),
             ('00000000-0000-0000-0000-000000000020'), ('00000000-0000-0000-0000-000000000030'),
             ('00000000-0000-0000-0000-000000000040'), ('00000000-0000-0000-0000-000000000050'),
             ('00000000-0000-0000-0000-000000000060')) demo (id)
ON CONFLICT (company_id) DO NOTHING;

-- Any other company the seeds gave connections to (same rule as V6).
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
SELECT DISTINCT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL::int, 10, NULL::int, 0, now()
FROM connections
ON CONFLICT (company_id) DO NOTHING;
