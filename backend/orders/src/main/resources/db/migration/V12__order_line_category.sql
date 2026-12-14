-- BL-52 follow-up (vault 35 §10/§11): category snapshot of the order line (leaf category of the master product at
-- T1), sent in OrderSubmitted.lines[].categoryId so the profit marts can group by category without a catalog lookup.
ALTER TABLE orders.order_lines
    ADD COLUMN IF NOT EXISTS category_id VARCHAR(64);
