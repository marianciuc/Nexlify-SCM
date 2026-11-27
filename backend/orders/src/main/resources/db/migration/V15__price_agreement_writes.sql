-- Contract price agreements written by the integration PRICE import (vault 24 §5.3: kontrahent + Indeks →
-- POST /api/v1/orders/price-agreements). The natural key stays (buyer, seller, offer, valid_from) from V7;
-- external_ref keeps the ERP key for the import report, the timestamps make re-sent rows auditable.
ALTER TABLE price_agreements ADD COLUMN IF NOT EXISTS external_ref VARCHAR(128);
ALTER TABLE price_agreements ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE price_agreements ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now();
-- Checkout lookup (PricingService): buyer + offer ids.
CREATE INDEX IF NOT EXISTS ix_price_agreements_buyer_offer ON price_agreements (buyer_company_id, offer_id);
