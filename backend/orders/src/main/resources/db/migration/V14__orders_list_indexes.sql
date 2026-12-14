-- GET /api/v1/orders list bounds (NFR-001 / PERF-API): newest-first pages per side, optionally filtered by status.
-- (buyer_company_id, placed_at DESC) and (seller_company_id, placed_at DESC) exist since V7.
-- Status filter per side keeps the placed_at order inside the index (no sort node); replaces the V7 buyer index
-- without placed_at.
CREATE INDEX IF NOT EXISTS ix_orders_buyer_status_placed ON orders (buyer_company_id, status, placed_at DESC);
CREATE INDEX IF NOT EXISTS ix_orders_seller_status_placed ON orders (seller_company_id, status, placed_at DESC);
DROP INDEX IF EXISTS ix_orders_buyer_status;
-- Platform readers (moderator / finance) list every order newest first.
CREATE INDEX IF NOT EXISTS ix_orders_placed_at ON orders (placed_at DESC);
-- Bulk loading of one list page: order_invoices / order_shipments / order_allocations / order_status_history and
-- disputes already have an order_id index (V7, V13); order_lines uses the unique (order_id, line_no).
