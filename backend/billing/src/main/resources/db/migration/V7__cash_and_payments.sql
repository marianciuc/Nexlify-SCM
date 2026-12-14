-- WS-4 Task 2: cash registers, payment journal, allocations, cash reports (RK), numbering, counterparty snapshots,
-- finance audit and invoices.settled_amount. M1 (settled between 0 and gross - credited) is kept by the service and
-- checked by the reconciliation query of the tests, not by a constraint.
CREATE TABLE cash_registers (
  id UUID PRIMARY KEY, company_id UUID NOT NULL,
  code VARCHAR(6) NOT NULL CHECK (code ~ '^[A-Z0-9]{1,6}$'), name VARCHAR(100) NOT NULL,
  currency VARCHAR(3) NOT NULL DEFAULT 'PLN' CHECK (currency = 'PLN'),
  opening_date DATE NOT NULL, opening_balance NUMERIC(15,2) NOT NULL CHECK (opening_balance >= 0),
  balance NUMERIC(15,2) NOT NULL CHECK (balance >= 0),
  status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ARCHIVED')), note VARCHAR(255),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID, created_by_email VARCHAR(255),
  updated_at TIMESTAMPTZ, updated_by UUID, updated_by_email VARCHAR(255), version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT uq_cash_register_code UNIQUE (company_id, code));

CREATE TABLE payment_entries (
  id UUID PRIMARY KEY, company_id UUID NOT NULL, number VARCHAR(32) NOT NULL,
  direction VARCHAR(3) NOT NULL CHECK (direction IN ('IN','OUT')),
  method VARCHAR(16) NOT NULL CHECK (method IN ('CASH','BANK_TRANSFER','CARD','OTHER')),
  purpose VARCHAR(20) NOT NULL CHECK (purpose IN ('COUNTERPARTY','BANK_DEPOSIT','BANK_WITHDRAWAL','OTHER')),
  amount NUMERIC(15,2) NOT NULL CHECK (amount > 0),
  allocated_amount NUMERIC(15,2) NOT NULL DEFAULT 0,
  payment_date DATE NOT NULL,
  register_id UUID REFERENCES cash_registers (id),
  counterparty_id UUID, counterparty_name VARCHAR(255), counterparty_nip VARCHAR(16), counterparty_address VARCHAR(512),
  party_name VARCHAR(255), description VARCHAR(500), bank_reference VARCHAR(128),
  split_payment BOOLEAN NOT NULL DEFAULT false, acknowledged_warnings VARCHAR(64),   -- 'CASH_LIMIT,SPLIT_PAYMENT'
  status VARCHAR(10) NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED','CANCELLED')),
  reverses_entry_id UUID REFERENCES payment_entries (id),
  cancel_reason VARCHAR(255), cancelled_at TIMESTAMPTZ, cancelled_by UUID, cancelled_by_email VARCHAR(255),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID, created_by_email VARCHAR(255),
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT uq_payment_entry_number UNIQUE (company_id, number),
  CONSTRAINT chk_pe_allocated CHECK (allocated_amount >= 0 AND allocated_amount <= amount),
  CONSTRAINT chk_pe_cancelled_unallocated CHECK (status = 'POSTED' OR allocated_amount = 0),
  CONSTRAINT chk_pe_cash_register CHECK ((method = 'CASH') = (register_id IS NOT NULL)),
  CONSTRAINT chk_pe_counterparty CHECK ((purpose = 'COUNTERPARTY') = (counterparty_id IS NOT NULL)),
  CONSTRAINT chk_pe_bank_ops CHECK (purpose NOT IN ('BANK_DEPOSIT','BANK_WITHDRAWAL') OR method = 'CASH'),
  CONSTRAINT chk_pe_deposit CHECK (purpose <> 'BANK_DEPOSIT' OR direction = 'OUT'),
  CONSTRAINT chk_pe_withdrawal CHECK (purpose <> 'BANK_WITHDRAWAL' OR direction = 'IN'),
  CONSTRAINT chk_pe_other_text CHECK (purpose <> 'OTHER' OR description IS NOT NULL));
CREATE UNIQUE INDEX uq_pe_bank_reference ON payment_entries (company_id, bank_reference)
  WHERE bank_reference IS NOT NULL AND status = 'POSTED';
CREATE UNIQUE INDEX uq_pe_storno ON payment_entries (reverses_entry_id)
  WHERE reverses_entry_id IS NOT NULL AND status = 'POSTED';
CREATE INDEX ix_pe_company_date ON payment_entries (company_id, payment_date DESC, number DESC);
CREATE INDEX ix_pe_counterparty ON payment_entries (company_id, counterparty_id) WHERE counterparty_id IS NOT NULL;
CREATE INDEX ix_pe_register_date ON payment_entries (register_id, payment_date) WHERE status = 'POSTED';
CREATE INDEX ix_pe_unallocated ON payment_entries (company_id, counterparty_id)
  WHERE status = 'POSTED' AND allocated_amount < amount;

CREATE TABLE payment_allocations (
  id UUID PRIMARY KEY, company_id UUID NOT NULL,
  payment_id UUID NOT NULL REFERENCES payment_entries (id),
  target_type VARCHAR(16) NOT NULL CHECK (target_type IN ('SALES_INVOICE','PURCHASE_INVOICE','PAYMENT')),
  invoice_id UUID REFERENCES invoices (id),
  purchase_invoice_id UUID,                      -- FK added in V8
  target_payment_id UUID REFERENCES payment_entries (id),
  amount NUMERIC(15,2) NOT NULL CHECK (amount > 0),
  status VARCHAR(10) NOT NULL DEFAULT 'LIVE' CHECK (status IN ('LIVE','RELEASED')),
  origin VARCHAR(20) NOT NULL CHECK (origin IN ('USER','AUTO','ADVANCE_INVOICE','CORRECTION','INVOICE_CANCELLED',
                                                'PAYMENT_CANCELLED','STORNO')),
  replaces_allocation_id UUID REFERENCES payment_allocations (id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID, created_by_email VARCHAR(255),
  released_at TIMESTAMPTZ, released_by UUID, released_by_email VARCHAR(255), release_reason VARCHAR(255),
  release_origin VARCHAR(20),
  CONSTRAINT chk_pa_target CHECK (
       (target_type = 'SALES_INVOICE'    AND invoice_id IS NOT NULL AND purchase_invoice_id IS NULL AND target_payment_id IS NULL)
    OR (target_type = 'PURCHASE_INVOICE' AND purchase_invoice_id IS NOT NULL AND invoice_id IS NULL AND target_payment_id IS NULL)
    OR (target_type = 'PAYMENT'          AND target_payment_id IS NOT NULL AND invoice_id IS NULL AND purchase_invoice_id IS NULL)),
  CONSTRAINT chk_pa_not_self CHECK (target_payment_id IS NULL OR target_payment_id <> payment_id),
  CONSTRAINT chk_pa_released CHECK ((status = 'RELEASED') = (released_at IS NOT NULL)));
CREATE INDEX ix_pa_payment ON payment_allocations (payment_id) WHERE status = 'LIVE';
CREATE INDEX ix_pa_invoice ON payment_allocations (invoice_id) WHERE status = 'LIVE' AND invoice_id IS NOT NULL;
CREATE INDEX ix_pa_target_payment ON payment_allocations (target_payment_id) WHERE status = 'LIVE' AND target_payment_id IS NOT NULL;
CREATE INDEX ix_pa_history ON payment_allocations (payment_id, created_at);

CREATE TABLE cash_reports (
  id UUID PRIMARY KEY, company_id UUID NOT NULL, register_id UUID NOT NULL REFERENCES cash_registers (id),
  number VARCHAR(32) NOT NULL, period_from DATE NOT NULL, period_to DATE NOT NULL,
  opening_balance NUMERIC(15,2) NOT NULL, total_in NUMERIC(15,2) NOT NULL, total_out NUMERIC(15,2) NOT NULL,
  closing_balance NUMERIC(15,2) NOT NULL, document_count INT NOT NULL,
  status VARCHAR(10) NOT NULL CHECK (status IN ('CLOSED','REOPENED')),
  closed_at TIMESTAMPTZ NOT NULL, closed_by UUID, closed_by_email VARCHAR(255),
  reopened_at TIMESTAMPTZ, reopened_by UUID, reopened_by_email VARCHAR(255), reopen_reason VARCHAR(255),
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT chk_cr_period CHECK (period_to >= period_from),
  CONSTRAINT chk_cr_math CHECK (closing_balance = opening_balance + total_in - total_out AND closing_balance >= 0),
  CONSTRAINT uq_cr_number UNIQUE (company_id, number),
  CONSTRAINT uq_cr_period UNIQUE (register_id, period_from));
CREATE INDEX ix_cr_register ON cash_reports (register_id, period_to DESC);

CREATE TABLE settlement_sequences (
  company_id UUID NOT NULL, series VARCHAR(16) NOT NULL, year INT NOT NULL, last_no INT NOT NULL,
  PRIMARY KEY (company_id, series, year));

CREATE TABLE counterparty_snapshots (   -- names for lists and PDFs; refreshed from inventory on every use
  company_id UUID NOT NULL, counterparty_id UUID NOT NULL, name VARCHAR(255) NOT NULL, nip VARCHAR(16),
  street VARCHAR(255), postal_code VARCHAR(16), city VARCHAR(128), country VARCHAR(2),
  is_customer BOOLEAN NOT NULL, is_supplier BOOLEAN NOT NULL, status VARCHAR(16) NOT NULL,
  payment_term_days INT, refreshed_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (company_id, counterparty_id));

CREATE TABLE finance_audit (
  id UUID PRIMARY KEY, company_id UUID NOT NULL, at TIMESTAMPTZ NOT NULL DEFAULT now(),
  actor_id UUID, actor_email VARCHAR(255) NOT NULL, action VARCHAR(40) NOT NULL,
  entity_type VARCHAR(24) NOT NULL, entity_id UUID NOT NULL, entity_number VARCHAR(64), details JSONB NOT NULL);
CREATE INDEX ix_fa_entity ON finance_audit (company_id, entity_id, at);
CREATE INDEX ix_fa_company ON finance_audit (company_id, at DESC);

ALTER TABLE invoices ADD COLUMN settled_amount NUMERIC(15,2) NOT NULL DEFAULT 0;
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_settled_kind CHECK (settled_amount = 0 OR kind IN ('DIRECT','ADVANCE'));
CREATE INDEX ix_invoices_receivables ON invoices (issuer_company_id, buyer_counterparty_id)
  WHERE kind IN ('DIRECT','ADVANCE') AND status <> 'CANCELLED';
