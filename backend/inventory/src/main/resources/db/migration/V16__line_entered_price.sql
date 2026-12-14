-- inventory: the unit price as entered on a document line that was entered in an additional unit of the product.
-- The goods value of such a line is entered_quantity x entered_price (exact in grosze); the base unit price is derived.
ALTER TABLE stock_document_lines ADD COLUMN entered_price NUMERIC(15,4);
