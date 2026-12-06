-- WS-2: stock documents (WZ/PZ) linked to direct sales / purchase orders and to the counterparty (all nullable).
-- Written only through StockDocumentService.saveDraftLinked; foreign keys are added with the tables they point to.
ALTER TABLE stock_documents ADD COLUMN counterparty_id UUID;
ALTER TABLE stock_documents ADD COLUMN sales_order_id UUID;
ALTER TABLE stock_documents ADD COLUMN purchase_order_id UUID;
ALTER TABLE stock_documents ADD COLUMN trade_order_no VARCHAR(32);
CREATE INDEX ix_stock_documents_sales_order ON stock_documents (owner_company_id, sales_order_id);
CREATE INDEX ix_stock_documents_purchase_order ON stock_documents (owner_company_id, purchase_order_id);

ALTER TABLE stock_document_lines ADD COLUMN order_line_id UUID;
CREATE INDEX ix_stock_document_lines_order_line ON stock_document_lines (order_line_id);

ALTER TABLE batch_movements ADD COLUMN counterparty_id UUID;
