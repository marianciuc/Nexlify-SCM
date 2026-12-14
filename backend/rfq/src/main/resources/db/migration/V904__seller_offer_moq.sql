-- I11 (vault note 23 §2.1): an award line is not less than the offer MOQ. The MOQ comes from inventory's
-- OfferUpserted.moq (every producer shape carries it since this change). Existing projection rows stay NULL
-- (= MOQ unknown, no check) until the next OfferUpserted of that offer backfills them; rfq does not read
-- inventory's tables.
ALTER TABLE seller_offers ADD COLUMN moq INT CHECK (moq IS NULL OR moq >= 1);
