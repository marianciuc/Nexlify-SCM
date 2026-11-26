-- billing schema (vault 11 §8, 07 §6, 35 §11). Replaces the never-applied skeleton V1 (dev only, no data).
-- Unqualified names: Flyway runs with default-schema=billing, the connection has currentSchema=billing.

-- Snapshot of company requisites used on invoices (from IssueInvoices payload / users billing-profile / seed).
CREATE TABLE company_profiles (
    company_id   UUID         PRIMARY KEY,
    name         VARCHAR(255) NOT NULL,
    nip          VARCHAR(16)  NOT NULL,
    address      VARCHAR(512) NOT NULL DEFAULT '',
    iban         VARCHAR(34)  NOT NULL DEFAULT '',
    email        VARCHAR(255),
    kyb_risk     VARCHAR(8)   NOT NULL DEFAULT 'MEDIUM',
    kyb_verified BOOLEAN      NOT NULL DEFAULT false,
    verified_at  TIMESTAMPTZ,
    synced_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_company_kyb CHECK (kyb_risk IN ('LOW', 'MEDIUM', 'HIGH'))
);

CREATE TABLE invoices (
    id                 UUID          PRIMARY KEY,
    number             VARCHAR(64)   NOT NULL,
    kind               VARCHAR(16)   NOT NULL,
    status             VARCHAR(16)   NOT NULL DEFAULT 'ISSUED',
    order_id           UUID,
    order_number       VARCHAR(64),
    issuer_company_id  UUID          NOT NULL,
    buyer_company_id   UUID          NOT NULL,
    issuer_name        VARCHAR(255)  NOT NULL,
    issuer_nip         VARCHAR(16)   NOT NULL,
    issuer_address     VARCHAR(512)  NOT NULL,
    issuer_iban        VARCHAR(34)   NOT NULL,
    buyer_name         VARCHAR(255)  NOT NULL,
    buyer_nip          VARCHAR(16)   NOT NULL,
    buyer_address      VARCHAR(512)  NOT NULL,
    seller_name        VARCHAR(255)  NOT NULL,          -- goods seller of the order (TRANSPORT shows it too)
    issued_at          TIMESTAMPTZ   NOT NULL,
    sale_date          DATE          NOT NULL,
    due_at             TIMESTAMPTZ,
    currency           VARCHAR(3)       NOT NULL DEFAULT 'PLN',
    net_amount         NUMERIC(15,2) NOT NULL,
    vat_amount         NUMERIC(15,2) NOT NULL,
    gross_amount       NUMERIC(15,2) NOT NULL,
    paid_amount        NUMERIC(15,2) NOT NULL DEFAULT 0,
    credited_amount    NUMERIC(15,2) NOT NULL DEFAULT 0, -- Σ |gross| of corrections issued against this invoice
    commission_net     NUMERIC(15,2),                    -- GOODS: platform commission snapshot (note 35 §4)
    commission_rate    NUMERIC(5,2),
    corrects_invoice_id UUID REFERENCES invoices (id),
    dispute_number     VARCHAR(64),
    reason             VARCHAR(255),
    period             VARCHAR(7),                          -- COMMISSION: billed month YYYY-MM
    transfer_id        UUID,                             -- TRANSPORT for an inter-warehouse transfer (WP-29)
    ksef_number        VARCHAR(64),
    version            BIGINT        NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT chk_invoice_kind CHECK (kind IN ('GOODS', 'TRANSPORT', 'COMMISSION', 'CORRECTION')),
    CONSTRAINT chk_invoice_status CHECK (status IN ('ISSUED', 'PARTIALLY_PAID', 'PAID', 'OVERDUE', 'CANCELLED', 'CORRECTED')),
    CONSTRAINT chk_invoice_paid CHECK (paid_amount >= 0 AND (kind = 'CORRECTION' OR paid_amount <= gross_amount)),
    CONSTRAINT uq_invoice_issuer_number UNIQUE (issuer_company_id, number)
);
CREATE UNIQUE INDEX uq_invoice_order_kind ON invoices (order_id, kind) WHERE kind IN ('GOODS', 'TRANSPORT') AND transfer_id IS NULL;
CREATE UNIQUE INDEX uq_commission_invoice ON invoices (issuer_company_id, buyer_company_id, period) WHERE kind = 'COMMISSION';
CREATE UNIQUE INDEX uq_transfer_invoice ON invoices (transfer_id) WHERE transfer_id IS NOT NULL;
CREATE INDEX ix_invoices_number ON invoices (number);
CREATE INDEX ix_invoices_order ON invoices (order_id);
CREATE INDEX ix_invoices_buyer ON invoices (buyer_company_id, issued_at DESC);
CREATE INDEX ix_invoices_issuer ON invoices (issuer_company_id, issued_at DESC);
CREATE INDEX ix_invoices_corrects ON invoices (corrects_invoice_id) WHERE corrects_invoice_id IS NOT NULL;
CREATE INDEX ix_invoices_open_due ON invoices (due_at) WHERE status IN ('ISSUED', 'PARTIALLY_PAID');

CREATE TABLE invoice_lines (
    id                  UUID          PRIMARY KEY,
    invoice_id          UUID          NOT NULL REFERENCES invoices (id) ON DELETE CASCADE,
    line_no             INT           NOT NULL,
    sku                 VARCHAR(128),
    name                VARCHAR(255)  NOT NULL,
    quantity            NUMERIC(14,3) NOT NULL,
    unit                VARCHAR(16)   NOT NULL DEFAULT 'szt.',
    unit_price_net      NUMERIC(15,2) NOT NULL,
    vat_rate            NUMERIC(5,2)  NOT NULL,
    net_amount          NUMERIC(15,2) NOT NULL,
    vat_amount          NUMERIC(15,2) NOT NULL,
    gross_amount        NUMERIC(15,2) NOT NULL,
    category_id         VARCHAR(64),
    commission_rate_pct NUMERIC(5,2),
    CONSTRAINT uq_invoice_line UNIQUE (invoice_id, line_no)
);

-- Gap-free numbering per issuer, series and month (I2): row locked with SELECT … FOR UPDATE.
CREATE TABLE invoice_sequences (
    issuer_company_id UUID        NOT NULL,
    series            VARCHAR(8)  NOT NULL,
    period            VARCHAR(7)     NOT NULL,
    last_no           INT         NOT NULL,
    PRIMARY KEY (issuer_company_id, series, period)
);

CREATE TABLE invoice_documents (
    invoice_id UUID        NOT NULL REFERENCES invoices (id) ON DELETE CASCADE,
    doc_kind   VARCHAR(16) NOT NULL,
    content    BYTEA       NOT NULL,
    sha256     VARCHAR(64)    NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (invoice_id, doc_kind)
);

-- One buyer action "pay the order" (one Stripe Checkout Session over GOODS + TRANSPORT, vault 11 §4.2a).
CREATE TABLE order_payments (
    id                       UUID          PRIMARY KEY,
    order_id                 UUID          NOT NULL,
    order_number             VARCHAR(64)   NOT NULL,
    buyer_company_id         UUID          NOT NULL,
    seller_name              VARCHAR(255)  NOT NULL,
    amount                   NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    method                   VARCHAR(16)   NOT NULL,
    status                   VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
    partial                  BOOLEAN       NOT NULL DEFAULT false,
    payer_email              VARCHAR(255)  NOT NULL DEFAULT '',
    card_last4               VARCHAR(4),
    gateway                  VARCHAR(16)   NOT NULL,
    stripe_session_id        VARCHAR(255),
    stripe_payment_intent_id VARCHAR(255),
    checkout_url             TEXT,
    failure_code             VARCHAR(64),
    idempotency_key          VARCHAR(128),
    created_by               UUID,
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at               TIMESTAMPTZ,
    completed_at             TIMESTAMPTZ,
    version                  BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_order_payment_method CHECK (method IN ('card', 'p24', 'transfer')),
    CONSTRAINT chk_order_payment_status CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'CANCELLED'))
);
CREATE UNIQUE INDEX uq_order_payment_idem ON order_payments (buyer_company_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX ix_order_payments_order ON order_payments (order_id);
CREATE INDEX ix_order_payments_session ON order_payments (stripe_session_id) WHERE stripe_session_id IS NOT NULL;
CREATE INDEX ix_order_payments_pending ON order_payments (expires_at) WHERE status IN ('PENDING', 'PROCESSING');

-- Allocation of money to one invoice (Stripe part of an order payment, or a bank transfer).
CREATE TABLE payments (
    id               UUID          PRIMARY KEY,
    invoice_id       UUID          NOT NULL REFERENCES invoices (id),
    order_payment_id UUID          REFERENCES order_payments (id),
    method           VARCHAR(16)   NOT NULL,
    channel          VARCHAR(16)   NOT NULL,
    amount           NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    currency         VARCHAR(3)       NOT NULL DEFAULT 'PLN',
    status           VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    bank_reference   VARCHAR(128),
    stripe_payment_intent_id VARCHAR(255),
    registered_by    UUID,
    failure_code     VARCHAR(64),
    refunded_amount  NUMERIC(15,2) NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    booked_at        TIMESTAMPTZ,
    CONSTRAINT chk_payment_method CHECK (method IN ('STRIPE', 'BANK_TRANSFER')),
    CONSTRAINT chk_payment_status CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'PARTIALLY_REFUNDED', 'REFUNDED')),
    CONSTRAINT chk_payment_refunded CHECK (refunded_amount >= 0 AND refunded_amount <= amount)
);
CREATE INDEX ix_payments_invoice ON payments (invoice_id);
CREATE INDEX ix_payments_order_payment ON payments (order_payment_id) WHERE order_payment_id IS NOT NULL;
CREATE UNIQUE INDEX uq_payment_bank_reference ON payments (invoice_id, bank_reference) WHERE bank_reference IS NOT NULL;

-- Stripe webhook dedupe (I5).
CREATE TABLE payment_events (
    stripe_event_id VARCHAR(255) PRIMARY KEY,
    event_type      VARCHAR(64)  NOT NULL,
    order_payment_id UUID,
    payload         JSONB        NOT NULL,
    processed_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Refund parts (Stripe automatic or manual "to do" for the finance officer, SCR-608).
CREATE TABLE refunds (
    id               UUID          PRIMARY KEY,
    number           VARCHAR(32)   NOT NULL UNIQUE,
    order_id         UUID          NOT NULL,
    order_number     VARCHAR(64)   NOT NULL,
    payment_id       UUID          REFERENCES payments (id),
    basis            VARCHAR(64)   NOT NULL,
    basis_kind       VARCHAR(16)   NOT NULL,
    buyer_company_id UUID          NOT NULL,
    buyer_name       VARCHAR(255)  NOT NULL,
    amount           NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    card_last4       VARCHAR(4)    NOT NULL DEFAULT '',
    mode             VARCHAR(8)    NOT NULL,
    status           VARCHAR(16)   NOT NULL,
    reason           VARCHAR(64)   NOT NULL,
    stripe_refund_id VARCHAR(255),
    executed_by      UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    refunded_at      TIMESTAMPTZ,
    CONSTRAINT chk_refund_basis CHECK (basis_kind IN ('DISPUTE', 'CANCELLED_ORDER')),
    CONSTRAINT chk_refund_mode CHECK (mode IN ('STRIPE', 'MANUAL')),
    CONSTRAINT chk_refund_status CHECK (status IN ('TO_DO', 'PROCESSING', 'REFUNDED', 'FAILED'))
);
CREATE INDEX ix_refunds_order ON refunds (order_id);
CREATE INDEX ix_refunds_payment ON refunds (payment_id);
CREATE INDEX ix_refunds_stripe ON refunds (stripe_refund_id) WHERE stripe_refund_id IS NOT NULL;

-- Commission rate schedule per (root) category, edited by FINANCE_OFFICER (note 35 §4, SCR-603).
CREATE TABLE commission_categories (
    category_id  VARCHAR(64)  PRIMARY KEY,
    name         VARCHAR(255) NOT NULL,
    seller_count INT          NOT NULL DEFAULT 0
);

CREATE TABLE commission_rate_changes (
    id          UUID         PRIMARY KEY,
    category_id VARCHAR(64)  NOT NULL REFERENCES commission_categories (category_id),
    from_rate   NUMERIC(5,2),
    to_rate     NUMERIC(5,2) NOT NULL,
    valid_from  DATE         NOT NULL,
    changed_by  VARCHAR(255),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_rate_range CHECK (to_rate >= 0 AND to_rate <= 20)
);
CREATE INDEX ix_rate_changes_category ON commission_rate_changes (category_id, valid_from DESC);

CREATE TABLE commission_accruals (
    id                UUID          PRIMARY KEY,
    order_id          UUID          NOT NULL,
    order_number      VARCHAR(64)   NOT NULL,
    seller_company_id UUID          NOT NULL,
    seller_name       VARCHAR(255)  NOT NULL,
    kind              VARCHAR(16)   NOT NULL,
    source_ref        VARCHAR(64)   NOT NULL,             -- orderId for ACCRUAL, correction invoice id for CORRECTION
    order_net         NUMERIC(15,2) NOT NULL,
    rate              NUMERIC(5,2)  NOT NULL,
    commission        NUMERIC(15,2) NOT NULL,
    period            VARCHAR(7)       NOT NULL,
    accrued_at        TIMESTAMPTZ   NOT NULL,
    invoice_id        UUID          REFERENCES invoices (id),
    CONSTRAINT chk_accrual_kind CHECK (kind IN ('ACCRUAL', 'CORRECTION')),
    CONSTRAINT uq_accrual_source UNIQUE (order_id, kind, source_ref)
);
CREATE INDEX ix_accruals_pending ON commission_accruals (seller_company_id, period) WHERE invoice_id IS NULL;
CREATE INDEX ix_accruals_invoice ON commission_accruals (invoice_id);

-- Bank statement lines of the platform account to reconcile (SCR-604).
CREATE TABLE bank_transfers (
    id                UUID          PRIMARY KEY,
    booked_at         DATE          NOT NULL,
    sender_account    VARCHAR(34)   NOT NULL,
    sender_name       VARCHAR(255)  NOT NULL,
    title             VARCHAR(255)  NOT NULL DEFAULT '',
    amount            NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    suggested_invoice VARCHAR(64),
    assigned_invoice  VARCHAR(64),
    overpayment       NUMERIC(15,2) NOT NULL DEFAULT 0,
    status            VARCHAR(16)   NOT NULL,
    imported_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    assigned_at       TIMESTAMPTZ,
    assigned_by       UUID,
    CONSTRAINT chk_transfer_status CHECK (status IN ('TO_ASSIGN', 'NO_MATCH', 'ASSIGNED'))
);
CREATE INDEX ix_bank_transfers_status ON bank_transfers (status, booked_at DESC);
