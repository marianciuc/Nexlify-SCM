-- inventory: master-catalog proposals, moderation, duplicate pairs, category attributes, brand aliases
-- (vault 33 §3.2, §4, §8; flow 47; frontend catalog/seller-types.ts, platform/types.ts, platform/catalog-admin-types.ts).

-- Seller product proposals (wizard SCR-207…211) and offer-on-existing-product records (source OFFER, LINKED).
CREATE TABLE product_proposals (
    id                   UUID          PRIMARY KEY,
    proposer_company_id  UUID          NOT NULL,
    proposer_user_id     UUID,
    source               VARCHAR(8)    NOT NULL DEFAULT 'PROPOSAL',
    status               VARCHAR(20)   NOT NULL,
    name                 VARCHAR(255)  NOT NULL,
    gtin                 VARCHAR(14),
    brand                VARCHAR(128)  NOT NULL DEFAULT '',
    category_id          VARCHAR(64)   REFERENCES categories (id),
    unit                 VARCHAR(64)   NOT NULL DEFAULT 'szt.',
    pallet_qty           INT           NOT NULL DEFAULT 0,
    sds_attached         BOOLEAN       NOT NULL DEFAULT FALSE,
    volume_l             VARCHAR(16),                    -- decimal strings ('10', '12.5') as entered (snapshot)
    ph                   VARCHAR(16),
    weight_kg            VARCHAR(16),
    photos               TEXT          NOT NULL DEFAULT '[]',   -- [{fileName, sizeMb}]
    payload              TEXT,                                  -- NewProductDraft JSON (resubmission)
    match_score          NUMERIC(4,3)  NOT NULL DEFAULT 0,
    candidates           TEXT          NOT NULL DEFAULT '[]',   -- [{productId, similarity}] best first
    master_product_id    UUID          REFERENCES master_products (id),   -- card created/attached at submit
    resulting_master_id  UUID          REFERENCES master_products (id),   -- final card after the decision
    offer_id             UUID          REFERENCES offers (id),
    history              TEXT          NOT NULL DEFAULT '[]',   -- [{at, event, note}]
    submitted_at         TIMESTAMPTZ   NOT NULL,
    sla_due_at           TIMESTAMPTZ   NOT NULL,
    decided_at           TIMESTAMPTZ,
    decided_by           VARCHAR(128),
    reject_reason        VARCHAR(16),
    reject_comment       TEXT,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_product_proposals_source CHECK (source IN ('PROPOSAL','OFFER')),
    CONSTRAINT ck_product_proposals_status CHECK (status IN
        ('SUBMITTED','AUTO_LINKED','IN_REVIEW','PROVISIONAL_CREATED','APPROVED','LINKED','REJECTED')),
    CONSTRAINT ck_product_proposals_reason CHECK (reject_reason IS NULL OR reject_reason IN
        ('DUPLICATE','INCOMPLETE','POLICY','WRONG_CATEGORY','OTHER'))
);
CREATE INDEX ix_product_proposals_queue ON product_proposals (submitted_at)
    WHERE status IN ('IN_REVIEW','PROVISIONAL_CREATED');
CREATE INDEX ix_product_proposals_proposer ON product_proposals (proposer_company_id, submitted_at);
CREATE INDEX ix_product_proposals_master ON product_proposals (master_product_id);

-- Category attribute schema (SCR-705 / DLG-705).
CREATE TABLE category_attributes (
    id              UUID          PRIMARY KEY,
    category_id     VARCHAR(64)   NOT NULL REFERENCES categories (id),
    name            VARCHAR(128)  NOT NULL,
    type            VARCHAR(16)   NOT NULL,
    unit            VARCHAR(32),
    required        BOOLEAN       NOT NULL DEFAULT FALSE,
    filterable      BOOLEAN       NOT NULL DEFAULT TRUE,
    allowed_values  TEXT          NOT NULL DEFAULT '[]',
    sort_order      INT           NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_category_attributes_type CHECK (type IN ('TEXT','NUMBER','NUMBER_UNIT','LIST','FILE','BOOLEAN'))
);
CREATE UNIQUE INDEX ux_category_attributes_name ON category_attributes (category_id, lower(name));

-- Brand synonyms used by matching (vault 33 §4.2 brand_aliases) and shown on SCR-707.
CREATE TABLE brand_aliases (
    alias  VARCHAR(128)  PRIMARY KEY,
    brand  VARCHAR(128)  NOT NULL
);
CREATE UNIQUE INDEX ux_brand_aliases_lower ON brand_aliases (lower(alias));
CREATE INDEX ix_brand_aliases_brand ON brand_aliases (lower(brand));

-- Duplicate candidates among live master products (nightly job / matching 0.70–0.90), SCR-703/704.
CREATE TABLE duplicate_pairs (
    id            UUID          PRIMARY KEY,
    product_a_id  UUID          NOT NULL REFERENCES master_products (id),
    product_b_id  UUID          NOT NULL REFERENCES master_products (id),
    score         NUMERIC(4,3)  NOT NULL,
    status        VARCHAR(10)   NOT NULL DEFAULT 'PENDING',
    category_id   VARCHAR(64)   NOT NULL REFERENCES categories (id),
    detected_at   TIMESTAMPTZ   NOT NULL,
    decided_at    TIMESTAMPTZ,
    decided_by    VARCHAR(128),
    version       BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_duplicate_pairs_status CHECK (status IN ('PENDING','DIFFERENT','MERGED')),
    CONSTRAINT ck_duplicate_pairs_distinct CHECK (product_a_id <> product_b_id)
);
CREATE UNIQUE INDEX ux_duplicate_pairs_pair ON duplicate_pairs
    (LEAST(product_a_id, product_b_id), GREATEST(product_a_id, product_b_id));
CREATE INDEX ix_duplicate_pairs_status ON duplicate_pairs (status, detected_at);
