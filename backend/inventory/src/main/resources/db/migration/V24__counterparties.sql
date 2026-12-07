-- WS-2: the counterparty directory of a company (customers and suppliers of direct sales and purchases).
CREATE TABLE counterparties (
    id                   UUID          PRIMARY KEY,
    company_id           UUID          NOT NULL,
    name                 VARCHAR(255)  NOT NULL,
    short_name           VARCHAR(64),
    nip                  VARCHAR(10),
    regon                VARCHAR(14),
    krs                  VARCHAR(10),
    street               VARCHAR(255),
    postal_code          VARCHAR(16),
    city                 VARCHAR(128),
    country              VARCHAR(2)    NOT NULL DEFAULT 'PL',
    email                VARCHAR(255),
    phone                VARCHAR(64),
    is_customer          BOOLEAN       NOT NULL,
    is_supplier          BOOLEAN       NOT NULL,
    payment_term_days    INT           NOT NULL DEFAULT 14 CHECK (payment_term_days >= 0),
    discount_pct         NUMERIC(5,2)  NOT NULL DEFAULT 0 CHECK (discount_pct >= 0 AND discount_pct <= 100),
    price_list_id        UUID,
    note                 TEXT,
    status               VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    vat_status           VARCHAR(32),
    registry_checked_at  TIMESTAMPTZ,
    platform_company_id  UUID,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by           VARCHAR(64),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by           VARCHAR(64),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_counterparties_kind CHECK (is_customer OR is_supplier)
);
CREATE UNIQUE INDEX uq_counterparties_company_nip ON counterparties (company_id, nip) WHERE nip IS NOT NULL;
CREATE INDEX ix_counterparties_company_status_name ON counterparties (company_id, status, lower(name));

ALTER TABLE stock_documents ADD CONSTRAINT fk_stock_documents_counterparty
    FOREIGN KEY (counterparty_id) REFERENCES counterparties (id);
ALTER TABLE batch_movements ADD CONSTRAINT fk_batch_movements_counterparty
    FOREIGN KEY (counterparty_id) REFERENCES counterparties (id);
CREATE INDEX ix_stock_documents_counterparty ON stock_documents (counterparty_id) WHERE counterparty_id IS NOT NULL;
CREATE INDEX ix_batch_movements_counterparty ON batch_movements (counterparty_id) WHERE counterparty_id IS NOT NULL;
