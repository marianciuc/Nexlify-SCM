-- WS-2: direct sales orders (ZS). No stock is reserved by an order: availability is computed on read.
-- trade_line_facts is the per-document-line fact table of issued sales / received purchases (written by WZ/PZ posting).
CREATE TABLE sales_orders (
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
    due_date        DATE,
    payment_term_days INT         NOT NULL,
    customer_ref    VARCHAR(64),
    note            TEXT,
    total_net       NUMERIC(15,2) NOT NULL DEFAULT 0,
    total_vat       NUMERIC(15,2),
    total_gross     NUMERIC(15,2),
    invoice_status  VARCHAR(16)   NOT NULL DEFAULT 'NOT_INVOICED',
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by      VARCHAR(255),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by      VARCHAR(255),
    confirmed_at    TIMESTAMPTZ,
    closed_at       TIMESTAMPTZ,
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_sales_orders_status CHECK (status IN ('DRAFT','CONFIRMED','PARTIALLY_ISSUED','ISSUED','CANCELLED','CLOSED')),
    CONSTRAINT uq_sales_orders_number UNIQUE (company_id, number)
);
CREATE INDEX ix_sales_orders_company_date ON sales_orders (company_id, order_date DESC);
CREATE INDEX ix_sales_orders_counterparty ON sales_orders (counterparty_id);
CREATE INDEX ix_sales_orders_open ON sales_orders (company_id, warehouse_id) WHERE status IN ('CONFIRMED','PARTIALLY_ISSUED');

CREATE TABLE sales_order_lines (
    id            UUID          PRIMARY KEY,
    order_id      UUID          NOT NULL REFERENCES sales_orders (id) ON DELETE CASCADE,
    line_no       INT           NOT NULL,
    product_id    UUID          NOT NULL REFERENCES products (id),
    unit_code     VARCHAR(16)   NOT NULL,
    quantity      INT           NOT NULL CHECK (quantity > 0),
    base_quantity INT           NOT NULL CHECK (base_quantity > 0),
    net_price     NUMERIC(15,4),
    discount_pct  NUMERIC(5,2)  NOT NULL DEFAULT 0,
    price_source  VARCHAR(16)   NOT NULL,
    vat_rate      VARCHAR(4)    NOT NULL,
    line_net      NUMERIC(15,2),
    line_vat      NUMERIC(15,2),
    line_gross    NUMERIC(15,2),
    issued_base   INT           NOT NULL DEFAULT 0,
    CONSTRAINT uq_sales_order_lines_no UNIQUE (order_id, line_no)
);
CREATE INDEX ix_sales_order_lines_product ON sales_order_lines (product_id);

CREATE TABLE trade_line_facts (
    document_line_id UUID          PRIMARY KEY,
    kind             VARCHAR(8)    NOT NULL CHECK (kind IN ('SALE','PURCHASE')),
    company_id       UUID          NOT NULL,
    order_id         UUID          NOT NULL,
    order_line_id    UUID          NOT NULL,
    product_id       UUID          NOT NULL,
    counterparty_id  UUID          NOT NULL,
    warehouse_id     UUID          NOT NULL,
    posted_at        TIMESTAMPTZ   NOT NULL,
    base_quantity    INT           NOT NULL,
    amount_net       NUMERIC(15,2) NOT NULL,
    cost_net         NUMERIC(15,2),
    reversed_at      TIMESTAMPTZ
);
CREATE INDEX ix_trade_line_facts_company_kind ON trade_line_facts (company_id, kind, posted_at);
CREATE INDEX ix_trade_line_facts_order_line ON trade_line_facts (order_line_id);

ALTER TABLE stock_documents
    ADD CONSTRAINT fk_stock_documents_sales_order FOREIGN KEY (sales_order_id) REFERENCES sales_orders (id);
