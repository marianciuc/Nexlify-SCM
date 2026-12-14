-- inventory: warehouse stock documents PZ/PZK/WZ/MM/RW/PW/INW, landed costs and stocktakes (vault 34, WP-27).
-- Batches (cost layers) and the batch card (batch_movements) live in V2; documents reference them for traceability.

CREATE TABLE stock_documents (
    id                   UUID          PRIMARY KEY,
    owner_company_id     UUID          NOT NULL,
    type                 VARCHAR(4)    NOT NULL,
    -- {TYPE}/{WH}/{YYYY}/{MM}/{seq}; NULL for a draft that was never numbered.
    number               VARCHAR(64),
    status               VARCHAR(12)   NOT NULL DEFAULT 'DRAFT',
    warehouse_id         UUID          NOT NULL REFERENCES warehouses (id),
    target_warehouse_id  UUID          REFERENCES warehouses (id),
    doc_date             DATE          NOT NULL,
    supplier_name        VARCHAR(255),
    supplier_doc_no      VARCHAR(128),
    reason               VARCHAR(32),
    transport            VARCHAR(32),
    note                 TEXT,
    -- PZK: corrected PZ number + the correction {costKind, amount, key} (JSON).
    ref_doc_no           VARCHAR(64),
    correction           TEXT,
    -- PZ additional (landed) costs [{id, kind, note, amount, key}] (JSON).
    costs                TEXT          NOT NULL DEFAULT '[]',
    counterparty         VARCHAR(512)  NOT NULL DEFAULT '',
    order_id             UUID,
    order_no             VARCHAR(64),
    auto_trip_no         VARCHAR(64),
    stocktake_id         UUID,
    value                NUMERIC(14,2) NOT NULL DEFAULT 0,
    created_by           VARCHAR(255)  NOT NULL,
    created_at           TIMESTAMPTZ   NOT NULL,
    posted_at            TIMESTAMPTZ,
    posted_by            VARCHAR(255),
    cancelled_at         TIMESTAMPTZ,
    cancelled_by         VARCHAR(255),
    cancel_reason        VARCHAR(512),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_stock_documents_type CHECK (type IN ('PZ','PZK','WZ','MM','RW','PW','INW')),
    CONSTRAINT ck_stock_documents_status CHECK (status IN ('DRAFT','POSTED','CANCELLED')),
    CONSTRAINT ck_stock_documents_posted_number CHECK (status <> 'POSTED' OR number IS NOT NULL),
    CONSTRAINT uq_stock_documents_number UNIQUE (owner_company_id, number)
);
CREATE INDEX ix_stock_documents_owner ON stock_documents (owner_company_id, doc_date DESC);
CREATE INDEX ix_stock_documents_ref ON stock_documents (owner_company_id, ref_doc_no) WHERE ref_doc_no IS NOT NULL;

CREATE TABLE stock_document_lines (
    id                  UUID          PRIMARY KEY,
    document_id         UUID          NOT NULL REFERENCES stock_documents (id) ON DELETE CASCADE,
    line_no             INT           NOT NULL,
    -- Client line id (`l1`), echoed back as StockDocLine.id.
    line_key            VARCHAR(64)   NOT NULL,
    offer_id            UUID          REFERENCES offers (id),
    batch_id            UUID          REFERENCES batches (id),
    product_name        VARCHAR(255)  NOT NULL DEFAULT '',
    short_name          VARCHAR(255)  NOT NULL DEFAULT '',
    gtin                VARCHAR(32),
    unit                VARCHAR(16)   NOT NULL DEFAULT 'szt.',
    batch_no            VARCHAR(64)   NOT NULL DEFAULT '',
    expires_at          DATE,
    quantity            INT           NOT NULL,
    price               NUMERIC(14,4) NOT NULL DEFAULT 0,
    weight_kg_per_unit  NUMERIC(12,4) NOT NULL DEFAULT 0,
    allocated           NUMERIC(14,2) NOT NULL DEFAULT 0,
    unit_cost           NUMERIC(14,2) NOT NULL DEFAULT 0,
    value               NUMERIC(14,2) NOT NULL DEFAULT 0,
    CONSTRAINT uq_stock_document_lines UNIQUE (document_id, line_no)
);
CREATE INDEX ix_stock_document_lines_batch ON stock_document_lines (batch_id);
CREATE INDEX ix_stock_document_lines_offer ON stock_document_lines (offer_id);

-- Gap-free numbering per warehouse, document type and month (upsert-increment under the row lock).
CREATE TABLE stock_document_sequences (
    warehouse_id  UUID        NOT NULL,
    type          VARCHAR(4)  NOT NULL,
    period        VARCHAR(7)  NOT NULL,   -- YYYY/MM
    last_no       INT         NOT NULL,
    PRIMARY KEY (warehouse_id, type, period)
);

CREATE TABLE stocktakes (
    id                  UUID          PRIMARY KEY,
    owner_company_id    UUID          NOT NULL,
    warehouse_id        UUID          NOT NULL REFERENCES warehouses (id),
    number              VARCHAR(64)   NOT NULL,
    zone_id             VARCHAR(64),
    blind               BOOLEAN       NOT NULL DEFAULT TRUE,
    counter_name        VARCHAR(255)  NOT NULL DEFAULT '',
    status              VARCHAR(12)   NOT NULL DEFAULT 'OPEN',
    positions           INT           NOT NULL DEFAULT 0,
    started_at          TIMESTAMPTZ   NOT NULL,
    started_by          VARCHAR(255),
    posted_at           TIMESTAMPTZ,
    posted_by           VARCHAR(255),
    posted_differences  INT,
    posted_value        NUMERIC(14,2),
    document_id         UUID          REFERENCES stock_documents (id),
    version             BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_stocktakes_status CHECK (status IN ('OPEN','COUNTING','COUNTED','APPROVED','POSTED','CANCELLED')),
    CONSTRAINT uq_stocktakes_number UNIQUE (owner_company_id, number)
);
CREATE INDEX ix_stocktakes_owner ON stocktakes (owner_company_id, started_at DESC);

CREATE TABLE stocktake_lines (
    id            UUID          PRIMARY KEY,
    stocktake_id  UUID          NOT NULL REFERENCES stocktakes (id) ON DELETE CASCADE,
    line_no       INT           NOT NULL,
    batch_id      UUID          NOT NULL REFERENCES batches (id),
    location      VARCHAR(64)   NOT NULL DEFAULT '',
    batch_no      VARCHAR(64)   NOT NULL DEFAULT '',
    product_name  VARCHAR(255)  NOT NULL DEFAULT '',
    -- System quantity snapshot taken when the sheet was opened.
    expected      INT           NOT NULL,
    counted       INT,
    recounted     BOOLEAN       NOT NULL DEFAULT FALSE,
    unit_cost     NUMERIC(14,4) NOT NULL DEFAULT 0,
    counted_at    TIMESTAMPTZ,
    CONSTRAINT ck_stocktake_lines_counted CHECK (counted IS NULL OR counted >= 0),
    CONSTRAINT uq_stocktake_lines UNIQUE (stocktake_id, line_no)
);
CREATE INDEX ix_stocktake_lines_batch ON stocktake_lines (batch_id);
