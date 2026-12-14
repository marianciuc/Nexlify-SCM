-- BL-15 / F-23: align rfq schema with vault note 07 §1, §10a (see docs/contracts/ddl-reconciliation.md).
-- Version 903, not 2: the local DB already has the demo seeds V900–V902 applied and rfq has no out-of-order in
-- profile `local`, so a V2 would be rejected by Flyway validate. On a clean DB without seeds it runs right after V1.

-- §10a.2: status columns carry a CHECK with the full value list (constants in rfq.domain.Rfq/Bid/Counter/Award).
ALTER TABLE rfqs ADD CONSTRAINT chk_rfqs_status CHECK (status IN
    ('DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING', 'AWARDED', 'CANCELLED'));
ALTER TABLE bids ADD CONSTRAINT chk_bids_status CHECK (status IN
    ('DRAFT', 'SUBMITTED', 'SHORTLISTED', 'COUNTERED', 'ACCEPTED', 'PARTIALLY_ACCEPTED', 'REJECTED', 'WITHDRAWN',
     'EXPIRED'));
ALTER TABLE counters ADD CONSTRAINT chk_counters_status CHECK (status IN ('OPEN', 'ANSWERED', 'EXPIRED'));
ALTER TABLE awards ADD CONSTRAINT chk_awards_status CHECK (status IN ('PENDING_ORDER', 'ORDER_CREATED', 'FAILED'));

-- §10a.1: indexes on FK columns.
CREATE INDEX IF NOT EXISTS idx_counters_rfq ON counters (rfq_id);
CREATE INDEX IF NOT EXISTS idx_counters_bid ON counters (bid_id);
CREATE INDEX IF NOT EXISTS idx_awards_bid ON awards (bid_id);

-- §1 money: NUMERIC(15,2) / unit cost NUMERIC(15,4) (precision widening only).
ALTER TABLE seller_offers ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE seller_offers ALTER COLUMN unit_cost TYPE NUMERIC(15, 4);
