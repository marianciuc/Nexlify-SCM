-- WS-3 Task 8: legal fields a Polish invoice needs for FA(3): per-company invoice settings, the seller's structured
-- address, and the per-rate totals of every direct invoice (stored at issue, never updated).

-- ------------------------------------------------------------------------------------------ invoice_settings

-- One row per company, created on the first PUT; a company without a row has the defaults (PRZELEW, no exemption).
CREATE TABLE invoice_settings (
    company_id             UUID         PRIMARY KEY,
    default_payment_method VARCHAR(16)  NOT NULL DEFAULT 'PRZELEW',
    exemption_basis_kind   VARCHAR(16),
    exemption_basis_text   VARCHAR(256),
    updated_at             TIMESTAMPTZ,
    updated_by             VARCHAR(255),
    version                BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_invoice_settings_method CHECK (default_payment_method IN ('PRZELEW', 'GOTOWKA', 'KARTA')),
    CONSTRAINT chk_invoice_settings_basis_kind CHECK (exemption_basis_kind IN ('USTAWA', 'DYREKTYWA', 'INNA')),
    CONSTRAINT chk_invoice_settings_basis_pair CHECK ((exemption_basis_kind IS NULL) = (exemption_basis_text IS NULL))
);

-- ---------------------------------------------------------------------------------------- company_profiles

ALTER TABLE company_profiles
    ADD COLUMN street      VARCHAR(255),
    ADD COLUMN postal_code VARCHAR(16),
    ADD COLUMN city        VARCHAR(128),
    ADD COLUMN country     VARCHAR(2);

-- --------------------------------------------------------------------------------------- invoice_rate_totals

-- Per VAT code: PROFORMA, ADVANCE (its parts) and DIRECT (VAT and ROZ alike) store the full delivered value before any
-- advance deduction; DIRECT_CORRECTION stores its signed deltas. Invoices issued before V3 have no rows.
CREATE TABLE invoice_rate_totals (
    invoice_id UUID          NOT NULL REFERENCES invoices (id),
    vat_code   VARCHAR(8)    NOT NULL,
    net        NUMERIC(15,2) NOT NULL,
    vat        NUMERIC(15,2) NOT NULL,
    gross      NUMERIC(15,2) NOT NULL,
    PRIMARY KEY (invoice_id, vat_code)
);
