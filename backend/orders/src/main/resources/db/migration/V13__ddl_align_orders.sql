-- BL-15 / F-23: align orders schema with vault note 07 §1, §10a (see docs/contracts/ddl-reconciliation.md).
-- Forward-only; every constraint was checked against the local demo data first.

-- §10a.2: status columns of own aggregates carry a CHECK with the full value list.
ALTER TABLE orders ADD CONSTRAINT chk_orders_status CHECK (status IN
    ('DRAFT', 'SUBMITTED', 'RESERVED', 'CANCELLED_OUT_OF_STOCK', 'AWAITING_PAYMENT', 'PAID', 'PAYMENT_FAILED',
     'IN_PROCESSING', 'SHIPPED', 'DELIVERED', 'COMPLETED', 'CANCELLED', 'DISPUTED'));          -- OrderStatus
ALTER TABLE order_status_history ADD CONSTRAINT chk_order_status_history_statuses CHECK (
    to_status IN ('DRAFT', 'SUBMITTED', 'RESERVED', 'CANCELLED_OUT_OF_STOCK', 'AWAITING_PAYMENT', 'PAID',
                  'PAYMENT_FAILED', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED', 'COMPLETED', 'CANCELLED', 'DISPUTED')
    AND (from_status IS NULL OR from_status IN ('DRAFT', 'SUBMITTED', 'RESERVED', 'CANCELLED_OUT_OF_STOCK',
                  'AWAITING_PAYMENT', 'PAID', 'PAYMENT_FAILED', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED', 'COMPLETED',
                  'CANCELLED', 'DISPUTED')));
ALTER TABLE order_saga ADD CONSTRAINT chk_order_saga_step CHECK (step IN
    ('RISK_REVIEW', 'RESERVING', 'INVOICING', 'AWAITING_PAYMENT', 'FULFILLING', 'IN_DELIVERY', 'CLOSING',
     'DISPUTED', 'COMPENSATING', 'DONE'));                                                     -- SagaStep
ALTER TABLE disputes ADD CONSTRAINT chk_disputes_status CHECK (status IN
    ('OPEN', 'UNDER_REVIEW', 'RESOLVED_ACCEPTED', 'RESOLVED_CREDIT', 'RESOLVED_REFUND'));        -- DisputeService
ALTER TABLE risk_reviews ADD CONSTRAINT chk_risk_reviews_status CHECK (status IN
    ('PENDING', 'APPROVED', 'REJECTED'));                                                      -- RiskReviewEn

-- §10a.3: amounts that cannot be negative; delivery window ordered.
ALTER TABLE orders ADD CONSTRAINT chk_orders_amounts CHECK (
    goods_net >= 0 AND vat_amount >= 0 AND delivery_price_net >= 0 AND total_gross >= 0 AND paid_gross >= 0);
ALTER TABLE orders ADD CONSTRAINT chk_orders_delivery_window CHECK (delivery_window_to >= delivery_window_from);
ALTER TABLE order_lines ADD CONSTRAINT chk_order_lines_amounts CHECK (unit_price_net >= 0 AND line_net >= 0);

-- §1 money: NUMERIC(15,2), unit cost NUMERIC(15,4) (precision widening only, scale unchanged).
ALTER TABLE order_lines ALTER COLUMN unit_price_net TYPE NUMERIC(15, 2);
ALTER TABLE order_lines ALTER COLUMN unit_cost_estimate TYPE NUMERIC(15, 4);
ALTER TABLE price_agreements ALTER COLUMN agreed_price_net TYPE NUMERIC(15, 2);
