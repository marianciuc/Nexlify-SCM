-- I5 (vault note 23 §2.1): a bid line respects the offer's order multiple ("кратность") and MOQ. The multiple comes
-- from inventory's OfferUpserted.orderMultiple (every producer shape carries it since this change). Existing
-- projection rows stay NULL (= multiple unknown, no check) until the next OfferUpserted of that offer backfills them.
ALTER TABLE seller_offers ADD COLUMN order_multiple INT CHECK (order_multiple IS NULL OR order_multiple >= 1);
