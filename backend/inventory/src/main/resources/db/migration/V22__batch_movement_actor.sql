-- Who booked a batch movement (R1): written by the stock ledger with the document, null for transfers and system rows.
-- Older rows keep null; the movements query falls back to the strict document match (number, type, instant, warehouse).
ALTER TABLE batch_movements ADD COLUMN actor VARCHAR(255);
