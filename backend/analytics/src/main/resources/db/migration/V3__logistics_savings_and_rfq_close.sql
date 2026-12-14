-- Logistics savings mart (note 13 §3.1, §5 GET /api/v1/analytics/logistics/savings) and RFQ close vs cancel.
--
-- logistic publishes `planningRunId` as the numeric run id (string "1188", logistics-events.schema.json: string), not
-- a UUID: the UUID columns silently dropped every real PlanningRunCompleted (only the UUID-keyed demo seed landed).
ALTER TABLE planning_run_facts ALTER COLUMN planning_run_id TYPE VARCHAR(64) USING planning_run_id::text;
ALTER TABLE trip_facts ALTER COLUMN planning_run_id TYPE VARCHAR(64) USING planning_run_id::text;
ALTER TABLE shipment_facts ALTER COLUMN planning_run_id TYPE VARCHAR(64) USING planning_run_id::text;

ALTER TABLE planning_run_facts
    ADD COLUMN savings_pct   NUMERIC(8,4),
    ADD COLUMN solve_millis  BIGINT,
    -- depots of the run's trips (tripsDetail[].depotId = depot code), '+'-joined like the run parameter "SZC1+WAW1"
    ADD COLUMN depot_ids     VARCHAR(255),
    ADD COLUMN last_event_at TIMESTAMPTZ;

ALTER TABLE trip_facts
    ADD COLUMN trip_number  VARCHAR(32),
    ADD COLUMN depot_id     VARCHAR(32),
    ADD COLUMN shipments    INT,
    ADD COLUMN sellers      INT,
    ADD COLUMN empty_km     NUMERIC(10,2);
CREATE INDEX idx_trip_facts_run ON trip_facts (planning_run_id);

-- RfqClosed = closed for offers (deadline or early by the buyer); RfqCancelled = cancelled. Both used to land in
-- cancelled_at; a close now has its own columns.
ALTER TABLE rfq_facts
    ADD COLUMN title            VARCHAR(255),
    ADD COLUMN deadline         TIMESTAMPTZ,
    ADD COLUMN closed_at        TIMESTAMPTZ,
    ADD COLUMN close_reason     VARCHAR(32),
    ADD COLUMN cancel_reason    VARCHAR(64),
    ADD COLUMN invited_sellers  INT,
    ADD COLUMN notified_sellers INT;
