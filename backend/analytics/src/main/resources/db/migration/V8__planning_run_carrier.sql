-- WS-6 §6.5: planning runs of partner fleets reach analytics too (PlanningRunCompleted carries carrierCompanyId).
-- Every run projected before is a platform run. Savings and platform logistics KPIs count the platform carrier only.
ALTER TABLE planning_run_facts
    ADD COLUMN carrier_company_id UUID NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001';
ALTER TABLE planning_run_facts ALTER COLUMN carrier_company_id DROP DEFAULT;
CREATE INDEX idx_planning_run_facts_carrier ON planning_run_facts (carrier_company_id, delivery_date);
