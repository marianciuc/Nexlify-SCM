-- inventory: precision of the movement-anomaly rules.

-- (1) the opening-stock import posts one PW with every product of a warehouse; the manual-compensation rule must never
--     pair its lines with an RW. The marker is set by StockDocumentService.postOpeningBalance; documents posted before
--     it existed are recognised by the note the import always wrote.
ALTER TABLE stock_documents ADD COLUMN opening_balance BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE stock_documents SET opening_balance = TRUE WHERE type = 'PW' AND note = 'Bilans otwarcia';

-- (2) a refusal also knows the free quantity of the whole product in the warehouse (all batches) when it happened; NULL for
--     refusals recorded before this column existed
ALTER TABLE issue_refusals ADD COLUMN product_available INT;
