-- WS-4 Task 9: the supplier invoice register (spec section 6.2) and the allocation foreign key V7 left open.

CREATE TABLE purchase_invoices (
  id UUID PRIMARY KEY, company_id UUID NOT NULL,
  kind VARCHAR(12) NOT NULL CHECK (kind IN ('INVOICE','CORRECTION')),
  corrects_id UUID REFERENCES purchase_invoices (id),
  counterparty_id UUID NOT NULL, counterparty_name VARCHAR(255) NOT NULL, counterparty_nip VARCHAR(16),
  number VARCHAR(64) NOT NULL, ksef_number VARCHAR(64),
  issue_date DATE NOT NULL, received_date DATE, due_date DATE,
  net NUMERIC(15,2) NOT NULL, vat NUMERIC(15,2) NOT NULL, gross NUMERIC(15,2) NOT NULL,
  split_payment BOOLEAN NOT NULL DEFAULT false,
  adjustments_amount NUMERIC(15,2) NOT NULL DEFAULT 0,   -- Σ gross of live corrections (INVOICE only)
  settled_amount NUMERIC(15,2) NOT NULL DEFAULT 0,       -- signed, §5.2
  purchase_order_id UUID, purchase_order_number VARCHAR(32), note VARCHAR(500), reason VARCHAR(255),
  status VARCHAR(12) NOT NULL DEFAULT 'REGISTERED' CHECK (status IN ('REGISTERED','CANCELLED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID, created_by_email VARCHAR(255),
  updated_at TIMESTAMPTZ, updated_by UUID, updated_by_email VARCHAR(255),
  cancelled_at TIMESTAMPTZ, cancelled_by UUID, cancelled_by_email VARCHAR(255), cancel_reason VARCHAR(255),
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT chk_pi_sum CHECK (net + vat = gross),
  CONSTRAINT chk_pi_kind CHECK ((kind = 'INVOICE' AND corrects_id IS NULL AND gross >= 0 AND due_date IS NOT NULL)
                             OR (kind = 'CORRECTION' AND corrects_id IS NOT NULL AND reason IS NOT NULL)),
  CONSTRAINT chk_pi_settled_kind CHECK (kind = 'INVOICE' OR (settled_amount = 0 AND adjustments_amount = 0)));
CREATE UNIQUE INDEX uq_pi_number ON purchase_invoices (company_id, counterparty_id, number) WHERE status = 'REGISTERED';
CREATE INDEX ix_pi_due ON purchase_invoices (company_id, due_date) WHERE status = 'REGISTERED' AND kind = 'INVOICE';
CREATE INDEX ix_pi_counterparty ON purchase_invoices (company_id, counterparty_id);
CREATE INDEX ix_pi_corrects ON purchase_invoices (corrects_id) WHERE corrects_id IS NOT NULL;
ALTER TABLE payment_allocations ADD CONSTRAINT fk_pa_purchase_invoice
  FOREIGN KEY (purchase_invoice_id) REFERENCES purchase_invoices (id);
CREATE INDEX ix_pa_purchase_invoice ON payment_allocations (purchase_invoice_id)
  WHERE status = 'LIVE' AND purchase_invoice_id IS NOT NULL;
