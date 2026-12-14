-- Saga participant bookkeeping: natural idempotency of ConsumeStock (per shipment) and order metadata on reservations.
CREATE TABLE reservation_consumptions (
    shipment_id     UUID         NOT NULL,
    reservation_id  UUID         NOT NULL REFERENCES reservations (id),
    consumed_at     TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (shipment_id, reservation_id)
);

ALTER TABLE reservations ADD COLUMN order_number VARCHAR(64);
ALTER TABLE reservations ADD COLUMN buyer_company_id UUID;
