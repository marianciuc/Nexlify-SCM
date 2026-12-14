-- inventory: extra stocktake lines (a product found where the sheet has no line for it) and mix-up hints
-- ("shortage of X + surplus of the similar Y") with their compensated INW lines.

-- (1) a stocktake line knows its product and location itself; an added line has no batch until the stocktake is posted
ALTER TABLE stocktake_lines ADD COLUMN product_id UUID REFERENCES products (id);
ALTER TABLE stocktake_lines ADD COLUMN location_id UUID REFERENCES warehouse_locations (id);
ALTER TABLE stocktake_lines ADD COLUMN added BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE stocktake_lines ADD COLUMN added_by VARCHAR(255);
ALTER TABLE stocktake_lines ADD COLUMN added_at TIMESTAMPTZ;
ALTER TABLE stocktake_lines ALTER COLUMN batch_id DROP NOT NULL;
ALTER TABLE stocktake_lines ADD CONSTRAINT ck_stocktake_lines_batch CHECK (batch_id IS NOT NULL OR added);

UPDATE stocktake_lines l SET product_id = b.offer_id, location_id = b.location_id
FROM batches b WHERE b.id = l.batch_id;

CREATE INDEX ix_stocktake_lines_product ON stocktake_lines (stocktake_id, product_id);

-- (2) INW lines of a compensated pair carry the reason and point to each other (the pair is inserted in one go,
--     so the reference is checked at commit)
ALTER TABLE stock_document_lines ADD COLUMN reason VARCHAR(32);
ALTER TABLE stock_document_lines ADD COLUMN linked_line_id UUID REFERENCES stock_document_lines (id) ON DELETE SET NULL
    DEFERRABLE INITIALLY DEFERRED;

-- (3) hints
CREATE TABLE mixup_hints
(
    id                  UUID          PRIMARY KEY,
    company_id          UUID          NOT NULL,
    warehouse_id        UUID          NOT NULL REFERENCES warehouses (id),
    source              VARCHAR(24)   NOT NULL,
    stocktake_id        UUID          REFERENCES stocktakes (id) ON DELETE CASCADE,
    shortage_product_id UUID          NOT NULL REFERENCES products (id),
    surplus_product_id  UUID          NOT NULL REFERENCES products (id),
    shortage_qty        INT           NOT NULL,
    surplus_qty         INT           NOT NULL,
    score               NUMERIC(4, 2) NOT NULL,
    value_diff          NUMERIC(15, 2) NOT NULL DEFAULT 0,
    status              VARCHAR(12)   NOT NULL DEFAULT 'NEW',
    decided_by          VARCHAR(255),
    decided_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_mixup_hints_source CHECK (source IN ('STOCKTAKE', 'ISSUE_REFUSED', 'REPEATED_PAIR', 'MIRRORED_USAGE',
                                                       'RECEIPT_ERROR')),
    CONSTRAINT ck_mixup_hints_status CHECK (status IN ('NEW', 'ACCEPTED', 'DISMISSED')),
    CONSTRAINT ck_mixup_hints_pair CHECK (shortage_product_id <> surplus_product_id)
);
CREATE UNIQUE INDEX uq_mixup_hints_stocktake_pair
    ON mixup_hints (stocktake_id, shortage_product_id, surplus_product_id) WHERE stocktake_id IS NOT NULL;
CREATE INDEX ix_mixup_hints_company ON mixup_hints (company_id, status, created_at DESC);
CREATE INDEX ix_mixup_hints_stocktake ON mixup_hints (stocktake_id);
