-- Savings on a consistent basis (planning run guard): which plan the trips come from and whether it still costs more
-- than the solo trips of its shipments.
--   plan_basis   VRP        — jsprit routes (consolidation)
--                SOLO_TRIPS — one trip per shipment: the jsprit plan was more expensive than the executable solo plan
--   cost_warning PLAN_ABOVE_SOLO — no solo-trip plan on this fleet is cheaper either (logged; NULL otherwise)
ALTER TABLE planning_runs
    ADD COLUMN plan_basis   VARCHAR(16) NOT NULL DEFAULT 'VRP' CHECK (plan_basis IN ('VRP', 'SOLO_TRIPS')),
    ADD COLUMN cost_warning VARCHAR(32);
