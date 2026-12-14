-- Dev-only (profile local), F-41: align the integration demo data with the canonical demo identity of the users seed
-- (backend/README.md "Canonical demo identity"). V900_1 is already applied (checksum), so it is corrected here.
-- Keyed by id, idempotent.

-- Connections are created by the users of the owning company (users seed names / ids).
UPDATE connections SET created_by = 'Piotr Rolny', created_by_user_id = '10000000-0000-0000-0000-000000000021'
WHERE id IN ('c0000000-0000-0000-0000-000000000201', 'c0000000-0000-0000-0000-000000000202');
UPDATE connections SET created_by = 'Anna Zielińska', created_by_user_id = '10000000-0000-0000-0000-000000000022'
WHERE id = 'c0000000-0000-0000-0000-000000000203';
UPDATE connections SET created_by = 'Tomasz Megowski', created_by_user_id = '10000000-0000-0000-0000-000000000031'
WHERE id = 'c0000000-0000-0000-0000-000000000301';
UPDATE connections SET created_by = 'Marek Bałtycki', created_by_user_id = '10000000-0000-0000-0000-000000000011'
WHERE id = 'c0000000-0000-0000-0000-000000000101';

-- The GTIN_NOT_FOUND demo rows of import #2211 used 5901234999990, which also fails the GS1 check digit (the row
-- would then be a format error, not "unknown GTIN"). 5901234999991 is check-digit valid and not in the catalog.
UPDATE import_job_rows SET raw_json = replace(raw_json, '5901234999990', '5901234999991'),
                           error_message = replace(error_message, '5901234999990', '5901234999991'),
                           error_detail = replace(error_detail, '5901234999990', '5901234999991')
WHERE job_id = 2211
  AND (raw_json LIKE '%5901234999990%' OR error_message LIKE '%5901234999990%' OR error_detail LIKE '%5901234999990%');
