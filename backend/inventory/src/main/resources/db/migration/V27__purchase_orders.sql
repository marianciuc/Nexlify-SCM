-- WS-2: purchase orders (ZZ). An order never moves stock: receiving goes through a PZ document linked to it.
CREATE TABLE purchase_orders (
    id              UUID          PRIMARY KEY,
    company_id      UUID          NOT NULL,
    number          VARCHAR(32),
    status          VARCHAR(24)   NOT NULL,
    counterparty_id UUID          NOT NULL REFERENCES counterparties (id),
    cp_name         VARCHAR(255),
    cp_nip          VARCHAR(10),
    cp_address      TEXT,
    warehouse_id    UUID          NOT NULL REFERENCES warehouses (id),
    order_date      DATE          NOT NULL,
    expected_date   DATE,
    supplier_ref    VARCHAR(64),
    note            TEXT,
    total_net       NUMERIC(15,2) NOT NULL DEFAULT 0,
    total_vat       NUMERIC(15,2),
    total_gross     NUMERIC(15,2),
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by      VARCHAR(255),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by      VARCHAR(255),
    sent_at         TIMESTAMPTZ,
    closed_at       TIMESTAMPTZ,
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_purchase_orders_status CHECK (status IN ('DRAFT','SENT','PARTIALLY_RECEIVED','RECEIVED','CANCELLED','CLOSED')),
    CONSTRAINT uq_purchase_orders_number UNIQUE (company_id, number)
);
CREATE INDEX ix_purchase_orders_company_date ON purchase_orders (company_id, order_date DESC);
CREATE INDEX ix_purchase_orders_counterparty ON purchase_orders (counterparty_id);

-- net_price is null while a draft line has no price (no last purchase price to default from); send refuses such a line.
CREATE TABLE purchase_order_lines (
    id            UUID          PRIMARY KEY,
    order_id      UUID          NOT NULL REFERENCES purchase_orders (id) ON DELETE CASCADE,
    line_no       INT           NOT NULL,
    product_id    UUID          NOT NULL REFERENCES products (id),
    unit_code     VARCHAR(16)   NOT NULL,
    quantity      INT           NOT NULL CHECK (quantity > 0),
    base_quantity INT           NOT NULL CHECK (base_quantity > 0),
    net_price     NUMERIC(15,4),
    vat_rate      VARCHAR(4)    NOT NULL,
    line_net      NUMERIC(15,2),
    line_vat      NUMERIC(15,2),
    line_gross    NUMERIC(15,2),
    received_base INT           NOT NULL DEFAULT 0,
    CONSTRAINT uq_purchase_order_lines_no UNIQUE (order_id, line_no)
);
CREATE INDEX ix_purchase_order_lines_product ON purchase_order_lines (product_id);

ALTER TABLE stock_documents
    ADD CONSTRAINT fk_stock_documents_purchase_order FOREIGN KEY (purchase_order_id) REFERENCES purchase_orders (id);

-- LastPurchasePrice: latest live purchase fact of a product.
CREATE INDEX ix_trade_line_facts_last_purchase ON trade_line_facts (company_id, product_id, posted_at DESC)
    WHERE kind = 'PURCHASE' AND reversed_at IS NULL;
