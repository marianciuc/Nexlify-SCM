-- Last CompanyRiskScored publication per buyer (note 36 §6-7: published on a tier change or once a day as the
-- heartbeat that keeps orders' company_risk.computed_at younger than R8's 48 h). NULL = never published, so the
-- first recompute after this migration republishes every buyer and refreshes orders' projection.
ALTER TABLE risk_scores ADD COLUMN risk_published_at TIMESTAMPTZ;
