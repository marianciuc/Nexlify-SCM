-- WS-8: Stripe Connect (connected accounts, transfers to sellers, payouts), subscription checkouts (WS-0 plans) and the
-- simulated deferred-payment financing ("kup teraz, zapłać później"). Amounts NUMERIC(15,2) PLN; ids are assigned in code.

-- A seller company's connected account (Express). One per company; `gateway` = the provider that created it (stripe | fake).
CREATE TABLE connected_accounts (
    company_id        UUID         PRIMARY KEY,
    gateway           VARCHAR(16)  NOT NULL,
    account_id        VARCHAR(64)  NOT NULL UNIQUE,
    details_submitted BOOLEAN      NOT NULL DEFAULT false,
    charges_enabled   BOOLEAN      NOT NULL DEFAULT false,
    payouts_enabled   BOOLEAN      NOT NULL DEFAULT false,
    transfers_enabled BOOLEAN      NOT NULL DEFAULT false,
    requirements_due  TEXT         NOT NULL DEFAULT '',
    disabled_reason   VARCHAR(128),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version           BIGINT       NOT NULL DEFAULT 0
);

-- Money owed to a seller for one settled payment (TRANSFER = Stripe Transfer, FINANCING = paid by the financing partner).
-- amount = payment - platform commission share (- partner fee for FINANCING); reversed_amount grows with refunds.
CREATE TABLE seller_transfers (
    id                   UUID          PRIMARY KEY,
    seller_company_id    UUID          NOT NULL,
    kind                 VARCHAR(12)   NOT NULL,
    order_id             UUID,
    order_number         VARCHAR(64),
    invoice_id           UUID,
    payment_id           UUID          REFERENCES payments (id),
    payment_intent_id    VARCHAR(255),
    agreement_id         UUID,
    gateway              VARCHAR(16)   NOT NULL,
    amount               NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    commission           NUMERIC(15,2) NOT NULL DEFAULT 0,
    partner_fee          NUMERIC(15,2) NOT NULL DEFAULT 0,
    reversed_amount      NUMERIC(15,2) NOT NULL DEFAULT 0,
    reverse_pending      NUMERIC(15,2) NOT NULL DEFAULT 0,
    currency             VARCHAR(3)    NOT NULL DEFAULT 'PLN',
    status               VARCHAR(12)   NOT NULL DEFAULT 'PENDING',
    transfer_group       VARCHAR(80),
    provider_transfer_id VARCHAR(64),
    destination_account  VARCHAR(64),
    failure_code         VARCHAR(64),
    attempts             INT           NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    transferred_at       TIMESTAMPTZ,
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_seller_transfer_kind CHECK (kind IN ('TRANSFER', 'FINANCING')),
    CONSTRAINT chk_seller_transfer_status CHECK (status IN ('PENDING', 'PAID', 'FAILED')),
    CONSTRAINT chk_seller_transfer_reversed CHECK (reversed_amount >= 0 AND reversed_amount <= amount AND reverse_pending >= 0)
);
CREATE UNIQUE INDEX uq_seller_transfer_payment ON seller_transfers (payment_id, kind) WHERE payment_id IS NOT NULL;
CREATE INDEX ix_seller_transfers_seller ON seller_transfers (seller_company_id, created_at DESC);
CREATE INDEX ix_seller_transfers_open ON seller_transfers (status, created_at) WHERE status = 'PENDING' OR reverse_pending > 0;

-- Stripe payouts of a connected account to the seller's bank (payout.* events of the Connect webhook).
CREATE TABLE seller_payouts (
    provider_payout_id VARCHAR(64)  PRIMARY KEY,
    company_id         UUID         NOT NULL,
    account_id         VARCHAR(64)  NOT NULL,
    amount             NUMERIC(15,2) NOT NULL,
    currency           VARCHAR(3)   NOT NULL DEFAULT 'PLN',
    status             VARCHAR(16)  NOT NULL,
    arrival_date       DATE,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_seller_payouts_company ON seller_payouts (company_id, created_at DESC);

-- Paying for a WS-0 plan. The plan is activated in users only after the provider confirms the payment (webhook).
CREATE TABLE subscription_checkouts (
    id                       UUID          PRIMARY KEY,
    company_id               UUID          NOT NULL,
    plan                     VARCHAR(32)   NOT NULL,
    modules                  VARCHAR(255)  NOT NULL DEFAULT '',
    amount                   NUMERIC(15,2) NOT NULL CHECK (amount >= 0),
    status                   VARCHAR(12)   NOT NULL DEFAULT 'PENDING',
    gateway                  VARCHAR(16)   NOT NULL,
    session_id               VARCHAR(255),
    provider_subscription_id VARCHAR(255),
    checkout_url             TEXT,
    payer_email              VARCHAR(255)  NOT NULL DEFAULT '',
    failure_code             VARCHAR(64),
    created_by               UUID,
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at               TIMESTAMPTZ,
    activated_at             TIMESTAMPTZ,
    period_end               TIMESTAMPTZ,
    version                  BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_subscription_checkout_status CHECK (status IN ('PENDING', 'ACTIVE', 'PAST_DUE', 'CANCELED', 'FAILED', 'EXPIRED'))
);
CREATE INDEX ix_subscription_checkouts_company ON subscription_checkouts (company_id, created_at DESC);
CREATE INDEX ix_subscription_checkouts_session ON subscription_checkouts (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX ix_subscription_checkouts_sub ON subscription_checkouts (provider_subscription_id) WHERE provider_subscription_id IS NOT NULL;

-- Deferred payment ("kup teraz, zapłać później"). The financing partner is SIMULATED (no real partner exists).
CREATE TABLE financing_agreements (
    id                UUID          PRIMARY KEY,
    order_id          UUID          NOT NULL,
    order_number      VARCHAR(64)   NOT NULL,
    buyer_company_id  UUID          NOT NULL,
    seller_company_id UUID          NOT NULL,
    buyer_name        VARCHAR(255)  NOT NULL DEFAULT '',
    seller_name       VARCHAR(255)  NOT NULL DEFAULT '',
    amount            NUMERIC(15,2) NOT NULL CHECK (amount > 0),
    term_days         INT           NOT NULL,
    fee_pct           NUMERIC(5,2)  NOT NULL,
    fee_amount        NUMERIC(15,2) NOT NULL,
    seller_payout     NUMERIC(15,2) NOT NULL,
    status            VARCHAR(12)   NOT NULL DEFAULT 'ACTIVE',
    partner           VARCHAR(32)   NOT NULL,
    partner_ref       VARCHAR(64)   NOT NULL,
    idempotency_key   VARCHAR(128),
    created_by        UUID,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    due_at            TIMESTAMPTZ   NOT NULL,
    overdue_at        TIMESTAMPTZ,
    repaid_at         TIMESTAMPTZ,
    repay_session_id  VARCHAR(255),
    repay_url         TEXT,
    version           BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_financing_term CHECK (term_days IN (14, 30)),
    CONSTRAINT chk_financing_status CHECK (status IN ('ACTIVE', 'REPAID', 'OVERDUE'))
);
CREATE INDEX ix_financing_buyer ON financing_agreements (buyer_company_id, created_at DESC);
CREATE INDEX ix_financing_seller ON financing_agreements (seller_company_id, created_at DESC);
CREATE INDEX ix_financing_due ON financing_agreements (due_at) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX uq_financing_order_open ON financing_agreements (order_id) WHERE status IN ('ACTIVE', 'OVERDUE');
CREATE UNIQUE INDEX uq_financing_idem ON financing_agreements (buyer_company_id, idempotency_key) WHERE idempotency_key IS NOT NULL;

ALTER TABLE payments DROP CONSTRAINT chk_payment_method;
ALTER TABLE payments ADD CONSTRAINT chk_payment_method CHECK (method IN ('STRIPE', 'BANK_TRANSFER', 'FINANCING'));

-- BLIK is its own method (own Checkout payment_method_types), next to card / p24 / transfer.
ALTER TABLE order_payments DROP CONSTRAINT chk_order_payment_method;
ALTER TABLE order_payments ADD CONSTRAINT chk_order_payment_method CHECK (method IN ('card', 'p24', 'blik', 'transfer'));
