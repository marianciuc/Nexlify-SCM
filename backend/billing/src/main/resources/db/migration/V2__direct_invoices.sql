-- WS-3: invoices a company issues to its own customers (pro forma, advance, VAT/settlement, line-level correction)
-- and their submission to KSeF. Marketplace rows keep their values: every new column is nullable or has a default.

-- ------------------------------------------------------------------------------------------------ invoices

-- A direct invoice may be addressed to a customer without a company account, a NIP or an address.
ALTER TABLE invoices ALTER COLUMN buyer_company_id DROP NOT NULL;
ALTER TABLE invoices ALTER COLUMN buyer_nip DROP NOT NULL;
ALTER TABLE invoices ALTER COLUMN buyer_address DROP NOT NULL;

ALTER TABLE invoices ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT 'ORDER';
UPDATE invoices SET source_type = 'TRANSFER' WHERE transfer_id IS NOT NULL;
UPDATE invoices SET source_type = 'COMMISSION' WHERE kind = 'COMMISSION' AND transfer_id IS NULL;
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_source CHECK (source_type IN ('ORDER', 'TRANSFER', 'COMMISSION', 'SALES_ORDER'));

ALTER TABLE invoices
    ADD COLUMN sales_order_id         UUID,
    ADD COLUMN sales_order_number     VARCHAR(32),
    ADD COLUMN buyer_counterparty_id  UUID,
    ADD COLUMN issuer_street          VARCHAR(255),
    ADD COLUMN issuer_postal_code     VARCHAR(16),
    ADD COLUMN issuer_city            VARCHAR(128),
    ADD COLUMN issuer_country         VARCHAR(2),
    ADD COLUMN buyer_street           VARCHAR(255),
    ADD COLUMN buyer_postal_code      VARCHAR(16),
    ADD COLUMN buyer_city             VARCHAR(128),
    ADD COLUMN buyer_country          VARCHAR(2),
    ADD COLUMN payment_term_days      INT,
    ADD COLUMN payment_method         VARCHAR(16),
    ADD COLUMN split_payment          BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN sale_date_from         DATE,
    ADD COLUMN advance_paid_at        DATE,
    ADD COLUMN fa_kind                VARCHAR(8),
    ADD COLUMN exemption_basis_kind   VARCHAR(16),
    ADD COLUMN exemption_basis_text   VARCHAR(256),
    ADD COLUMN ksef_status            VARCHAR(16) NOT NULL DEFAULT 'NOT_APPLICABLE',
    ADD COLUMN ksef_reference         VARCHAR(64),
    ADD COLUMN ksef_error_code        VARCHAR(64),
    ADD COLUMN ksef_error_text        VARCHAR(1024),
    ADD COLUMN ksef_accepted_at       TIMESTAMPTZ,
    ADD COLUMN xml_sha256             VARCHAR(64);

ALTER TABLE invoices ADD CONSTRAINT chk_invoice_payment_method CHECK (payment_method IN ('PRZELEW', 'GOTOWKA', 'KARTA'));
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_fa_kind CHECK (fa_kind IN ('VAT', 'ZAL', 'ROZ', 'KOR', 'KOR_ZAL', 'KOR_ROZ'));
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_ksef_status
    CHECK (ksef_status IN ('NOT_APPLICABLE', 'PENDING', 'SENT', 'ACCEPTED', 'REJECTED'));

-- DIRECT_CORRECTION is 17 characters
ALTER TABLE invoices ALTER COLUMN kind TYPE VARCHAR(24);
ALTER TABLE invoices DROP CONSTRAINT chk_invoice_kind;
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_kind CHECK (kind IN
    ('GOODS', 'TRANSPORT', 'COMMISSION', 'CORRECTION', 'PROFORMA', 'ADVANCE', 'DIRECT', 'DIRECT_CORRECTION'));

-- A correction carries a negative gross, so the paid <= gross rule does not apply to it.
ALTER TABLE invoices DROP CONSTRAINT chk_invoice_paid;
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_paid
    CHECK (paid_amount >= 0 AND (kind IN ('CORRECTION', 'DIRECT_CORRECTION') OR paid_amount <= gross_amount));

CREATE INDEX ix_invoices_sales_order ON invoices (issuer_company_id, sales_order_id) WHERE sales_order_id IS NOT NULL;

-- ------------------------------------------------------------------------------------------- invoice_lines

ALTER TABLE invoice_lines ALTER COLUMN vat_rate DROP NOT NULL;
ALTER TABLE invoice_lines ALTER COLUMN unit_price_net TYPE NUMERIC(15,4);

-- vat_code holds the internal code; the FA(3) code ("0 KR", "zw", "np I", ...) is derived when the XML is built.
ALTER TABLE invoice_lines
    ADD COLUMN sales_order_line_id  UUID,
    ADD COLUMN product_id           UUID,
    ADD COLUMN vat_code             VARCHAR(4),
    ADD COLUMN base_quantity        INT,
    ADD COLUMN corrects_line_id     UUID REFERENCES invoice_lines (id),
    ADD COLUMN before_quantity      NUMERIC(14,3),
    ADD COLUMN before_unit_price_net NUMERIC(15,4),
    ADD COLUMN before_vat_code      VARCHAR(4),
    ADD COLUMN before_net_amount    NUMERIC(15,2);

ALTER TABLE invoice_lines ADD CONSTRAINT chk_invoice_line_vat_code CHECK (vat_code IN ('23', '8', '5', '0', 'ZW', 'NP'));
ALTER TABLE invoice_lines ADD CONSTRAINT chk_invoice_line_before_vat_code CHECK (before_vat_code IN ('23', '8', '5', '0', 'ZW', 'NP'));

CREATE INDEX ix_invoice_lines_sales_order_line ON invoice_lines (sales_order_line_id) WHERE sales_order_line_id IS NOT NULL;

-- ------------------------------------------------------------------------------------------ invoice_advances

-- Advance invoices deducted by a settlement invoice (ROZ): one row per advance and VAT code.
CREATE TABLE invoice_advances (
    id                 UUID          PRIMARY KEY,
    invoice_id         UUID          NOT NULL REFERENCES invoices (id) ON DELETE CASCADE,
    advance_invoice_id UUID          NOT NULL REFERENCES invoices (id),
    vat_code           VARCHAR(4)    NOT NULL,
    gross              NUMERIC(15,2) NOT NULL CHECK (gross > 0),
    net                NUMERIC(15,2) NOT NULL,
    vat                NUMERIC(15,2) NOT NULL
);
CREATE INDEX ix_invoice_advances_advance ON invoice_advances (advance_invoice_id);
