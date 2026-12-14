-- Editable EU 561 crew rates per carrier (owner decision: parameters, not constants). Read by hos.CrewPlanner via
-- crew.CrewRatesService for quotes (SoloCostEstimator) and planning runs (HoursOfServiceCheck, trip cost).
-- No seed row on purpose: while a carrier has no row the nexlify.logistic.crew.* defaults (180 PLN / 45 PLN/h / 1.5,
-- env-overridable) apply; the first PUT /planning/settings/crew-rates stores the carrier's own values.
CREATE TABLE crew_rates (
    carrier_company_id     UUID PRIMARY KEY,
    overnight_allowance    NUMERIC(10, 2) NOT NULL CHECK (overnight_allowance >= 0),
    second_driver_per_hour NUMERIC(10, 2) NOT NULL CHECK (second_driver_per_hour >= 0),
    overtime_factor        NUMERIC(5, 3)  NOT NULL CHECK (overtime_factor >= 1),
    updated_at             TIMESTAMPTZ    NOT NULL
);
