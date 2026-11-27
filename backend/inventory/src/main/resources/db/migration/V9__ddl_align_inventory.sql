-- BL-15 / F-23: align inventory schema with vault note 07 §1, §10a (see docs/contracts/ddl-reconciliation.md).
-- Forward-only. On the local DB it runs out of order after the V9xx seeds (profile `local` has out-of-order).

-- §10a.1: PostgreSQL does not index FK columns; every FK column that is not leading in a PK/UNIQUE/index gets one.
CREATE INDEX IF NOT EXISTS ix_master_products_merged_into ON master_products (merged_into_id) WHERE merged_into_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_stock_levels_warehouse ON stock_levels (warehouse_id);
CREATE INDEX IF NOT EXISTS ix_stock_documents_warehouse ON stock_documents (warehouse_id);
CREATE INDEX IF NOT EXISTS ix_stock_documents_target_wh ON stock_documents (target_warehouse_id) WHERE target_warehouse_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_stocktakes_warehouse ON stocktakes (warehouse_id);
CREATE INDEX IF NOT EXISTS ix_stocktakes_document ON stocktakes (document_id) WHERE document_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_stock_transfers_from_wh ON stock_transfers (from_warehouse_id);
CREATE INDEX IF NOT EXISTS ix_stock_transfers_to_wh ON stock_transfers (to_warehouse_id);
CREATE INDEX IF NOT EXISTS ix_stock_transfers_offer ON stock_transfers (offer_id);
CREATE INDEX IF NOT EXISTS ix_stock_transfer_lines_source_batch ON stock_transfer_lines (source_batch_id);
CREATE INDEX IF NOT EXISTS ix_stock_transfer_lines_dest_batch ON stock_transfer_lines (dest_batch_id) WHERE dest_batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_rebalance_proposals_from_wh ON rebalance_proposals (from_warehouse_id);
CREATE INDEX IF NOT EXISTS ix_rebalance_proposals_to_wh ON rebalance_proposals (to_warehouse_id);
CREATE INDEX IF NOT EXISTS ix_rebalance_proposals_offer ON rebalance_proposals (offer_id);
CREATE INDEX IF NOT EXISTS ix_rebalance_proposals_transfer ON rebalance_proposals (transfer_id) WHERE transfer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_fulfilment_orders_warehouse ON fulfilment_orders (warehouse_id);
CREATE INDEX IF NOT EXISTS ix_fulfilment_lines_offer ON fulfilment_lines (offer_id);
CREATE INDEX IF NOT EXISTS ix_fulfilment_lines_batch ON fulfilment_lines (batch_id);
CREATE INDEX IF NOT EXISTS ix_product_proposals_category ON product_proposals (category_id);
CREATE INDEX IF NOT EXISTS ix_product_proposals_offer ON product_proposals (offer_id) WHERE offer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_product_proposals_resulting ON product_proposals (resulting_master_id) WHERE resulting_master_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_duplicate_pairs_product_a ON duplicate_pairs (product_a_id);
CREATE INDEX IF NOT EXISTS ix_duplicate_pairs_product_b ON duplicate_pairs (product_b_id);
CREATE INDEX IF NOT EXISTS ix_duplicate_pairs_category ON duplicate_pairs (category_id);
CREATE INDEX IF NOT EXISTS ix_reservation_consumptions_res ON reservation_consumptions (reservation_id);

-- §1 money: NUMERIC(15,2), unit cost / unit price NUMERIC(15,4) (precision widening only, scale unchanged).
ALTER TABLE offers ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE offers ALTER COLUMN unit_cost TYPE NUMERIC(15, 4);
ALTER TABLE offer_price_history ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE offer_margin_overrides ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE markup_rules ALTER COLUMN example_cost TYPE NUMERIC(15, 2);
ALTER TABLE price_list_items ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE price_contract_lines ALTER COLUMN net_price TYPE NUMERIC(15, 2);
ALTER TABLE batches ALTER COLUMN unit_cost TYPE NUMERIC(15, 4);
ALTER TABLE batches ALTER COLUMN pending_cost_delta TYPE NUMERIC(15, 4);
ALTER TABLE batch_movements ALTER COLUMN unit_cost TYPE NUMERIC(15, 4);
ALTER TABLE stock_documents ALTER COLUMN value TYPE NUMERIC(15, 2);
ALTER TABLE stock_document_lines ALTER COLUMN price TYPE NUMERIC(15, 4);
ALTER TABLE stock_document_lines ALTER COLUMN unit_cost TYPE NUMERIC(15, 2);
ALTER TABLE stock_document_lines ALTER COLUMN value TYPE NUMERIC(15, 2);
ALTER TABLE stock_document_lines ALTER COLUMN allocated TYPE NUMERIC(15, 2);
ALTER TABLE stock_transfers ALTER COLUMN unit_cost_before TYPE NUMERIC(15, 4);
ALTER TABLE stock_transfers ALTER COLUMN unit_cost_after TYPE NUMERIC(15, 4);
ALTER TABLE stocktakes ALTER COLUMN posted_value TYPE NUMERIC(15, 2);
ALTER TABLE stocktake_lines ALTER COLUMN unit_cost TYPE NUMERIC(15, 4);
