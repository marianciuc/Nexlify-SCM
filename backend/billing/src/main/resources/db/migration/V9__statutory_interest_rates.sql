-- WS-4 (spec 6.3): statutory interest for delay in commercial transactions, used only for the interest estimate in
-- settlements. A row covers its half-year [valid_from, valid_from + 6 months), so valid_from is 1 January or 1 July.
-- Values are the verified ones of docs/contracts/settlement-legal-findings.md ("rates: verified 6 rows from
-- 2024-01-01 to 2026-07-01"); the notice for 2027-01-01 is added when it is published (no rate = no estimate).

CREATE TABLE statutory_interest_rates (
  valid_from DATE PRIMARY KEY,
  rate_pct NUMERIC(5,2) NOT NULL CHECK (rate_pct > 0),
  source VARCHAR(255) NOT NULL,
  CONSTRAINT chk_sir_half_year CHECK (extract(day from valid_from) = 1 AND extract(month from valid_from) IN (1, 7)));

INSERT INTO statutory_interest_rates (valid_from, rate_pct, source) VALUES
  ('2024-01-01', 15.75, 'M.P. 2023 poz. 1465'),
  ('2024-07-01', 15.75, 'M.P. 2024 poz. 546'),
  ('2025-01-01', 15.75, 'M.P. 2024 poz. 1106'),
  ('2025-07-01', 15.25, 'M.P. 2025 poz. 602'),
  ('2026-01-01', 14.00, 'M.P. 2025 poz. 1257'),
  ('2026-07-01', 13.75, 'M.P. 2026 poz. 642');
