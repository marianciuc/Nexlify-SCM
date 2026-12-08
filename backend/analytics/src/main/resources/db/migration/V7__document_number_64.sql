-- inventory's stock_documents.number is VARCHAR(64); a longer number than 32 made the analytics-demand record fail on
-- every retry. V5 stays as applied.
ALTER TABLE direct_sale_lines     ALTER COLUMN document_number TYPE VARCHAR(64);
ALTER TABLE direct_purchase_lines ALTER COLUMN document_number TYPE VARCHAR(64);
