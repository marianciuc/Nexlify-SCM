-- inventory: signals of the nightly movement-anomaly rules (mix-up hints of the sources other than a stocktake).

-- (1) a refused issue (insufficient stock) is remembered although its posting rolled back
CREATE TABLE issue_refusals
(
    id            UUID        PRIMARY KEY,
    company_id    UUID        NOT NULL,
    warehouse_id  UUID        NOT NULL,
    product_id    UUID        NOT NULL,
    document_type VARCHAR(4)  NOT NULL,
    requested     INT         NOT NULL,
    available     INT         NOT NULL,
    at            TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_issue_refusals_company_at ON issue_refusals (company_id, at);

-- (2) pairs the user already settled by hand (RW + PW, a corrected receipt): never hinted, they only raise the score
CREATE TABLE mixup_pair_memory
(
    company_id   UUID        NOT NULL,
    warehouse_id UUID        NOT NULL,
    product_a    UUID        NOT NULL,
    product_b    UUID        NOT NULL,
    kind         VARCHAR(24) NOT NULL,
    seen_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, warehouse_id, product_a, product_b, kind),
    CONSTRAINT ck_mixup_pair_memory_kind CHECK (kind IN ('MANUAL_COMPENSATION', 'RECEIPT_CORRECTION')),
    CONSTRAINT ck_mixup_pair_memory_order CHECK (product_a < product_b)
);

-- (3) one open (NEW) hint per pair and source for the hints that belong to no stocktake (V19 covers the stocktake ones)
CREATE UNIQUE INDEX uq_mixup_hints_open_signal
    ON mixup_hints (warehouse_id, source, shortage_product_id, surplus_product_id)
    WHERE stocktake_id IS NULL AND status = 'NEW';

-- (4) the usage rule reads the issues of a few weeks by date
CREATE INDEX ix_batch_movements_at ON batch_movements (at);
