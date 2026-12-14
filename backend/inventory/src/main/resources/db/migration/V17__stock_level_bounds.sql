-- inventory: upper bound and reorder quantity of a stock level (product x warehouse); both optional.
ALTER TABLE stock_levels ADD COLUMN max_level int;
ALTER TABLE stock_levels ADD COLUMN reorder_qty int;
ALTER TABLE stock_levels ADD CONSTRAINT ck_stock_levels_max CHECK (max_level IS NULL OR max_level >= reorder_point);
ALTER TABLE stock_levels ADD CONSTRAINT ck_stock_levels_reorder_qty CHECK (reorder_qty IS NULL OR reorder_qty > 0);
