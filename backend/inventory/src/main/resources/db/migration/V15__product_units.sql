-- inventory: additional units of a product (carton = 12 base units) and the quantity as entered on a document line.
-- Stock stays in base units; the entered quantity/unit only document what the operator typed.

CREATE TABLE product_units (
    product_id  UUID        NOT NULL REFERENCES products (id),
    unit_code   VARCHAR(16) NOT NULL REFERENCES units (code),
    factor      INT         NOT NULL,
    gtin        VARCHAR(14),
    PRIMARY KEY (product_id, unit_code),
    CONSTRAINT ck_product_units_factor CHECK (factor >= 2)
);
CREATE INDEX ix_product_units_gtin ON product_units (gtin) WHERE gtin IS NOT NULL;

ALTER TABLE stock_document_lines
    ADD COLUMN entered_quantity INT,
    ADD COLUMN entered_unit     VARCHAR(16);
