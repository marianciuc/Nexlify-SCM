package com.marianciuc.nexifly.inventory.common;

/**
 * {@code @PreAuthorize} expressions for the inventory endpoints (vault note 03 §5.1, ADR-031).
 * Ownership (🔒own) is enforced separately with the caller's tenant (JWT claim {@code company_id}).
 */
public final class Roles {

    /** Master catalog view/search: every authenticated user. */
    public static final String CATALOG_READ = "isAuthenticated()";
    /** Offer ranking for the buyer (vault 39 §5 best-offers: PURCHASER). */
    public static final String BUYER_RANKING = "hasAnyRole('PURCHASER','COMPANY_ADMIN')";
    /** Product proposal (seller). */
    public static final String PROPOSAL_SUBMIT = "hasAnyRole('SALES_MANAGER','COMPANY_ADMIN')";
    /** Moderation, merges, category attributes (write). */
    public static final String MODERATION_WRITE = "hasRole('CATALOG_MODERATOR')";
    /** Moderation (read). */
    public static final String MODERATION_READ = "hasAnyRole('CATALOG_MODERATOR','PLATFORM_ADMIN','PLATFORM_MODERATOR')";
    /** Offers, prices, tiers, price lists, markups — write. */
    public static final String OFFER_WRITE = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER')";
    /**
     * Master product packaging — write (vault 33 §7 {@code PUT /catalog/products/{id}/packaging}): moderator; sellers
     * only for their own PROVISIONAL product or a product without packaging (checked in MasterPackagingService).
     */
    public static final String PACKAGING_WRITE = "hasAnyRole('CATALOG_MODERATOR','SALES_MANAGER','COMPANY_ADMIN')";
    /** Offers, prices — read. */
    public static final String OFFER_READ = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','COMPANY_FINANCE','PLATFORM_MODERATOR','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR')";
    /** Price below the margin threshold (override): owner only. */
    public static final String MARGIN_OVERRIDE = "hasRole('COMPANY_ADMIN')";
    /** Warehouses, pickup windows, docks — write. */
    public static final String WAREHOUSE_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Warehouses — read. */
    public static final String WAREHOUSE_READ = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE','LOGISTICS_PLANNER','LOGISTICS_OPERATOR','PLATFORM_MODERATOR')";
    /** Stock and batches — read. */
    public static final String STOCK_READ = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE','PLATFORM_MODERATOR','SYSTEM_INTERNAL')";
    /** ERP imports by the integration service (system identity + X-Acting-Company-Id). */
    public static final String SYSTEM_IMPORT = "hasRole('SYSTEM_INTERNAL')";
    /** Service-to-service reads ({@code /api/v1/internal/**}): system identity only. */
    public static final String SYSTEM_INTERNAL = SYSTEM_IMPORT;
    /** PZ, WZ, MM, stocktake lines (operator level). */
    public static final String STOCK_DOC_WRITE = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Landed costs, PZK, RW, PW, reversal, stocktake approval (supervisor level). */
    public static final String STOCK_DOC_APPROVE = "hasAnyRole('WAREHOUSE_SUPERVISOR','COMPANY_FINANCE')";
    /** Stock valuation at a date (vault 34 §9 {@code GET /inventory/valuation}): finance and supervisor, own company. */
    public static final String STOCK_VALUATION = "hasAnyRole('COMPANY_FINANCE','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN')";
    /** Batch trace (vault 34 §9): warehouse roles, sales manager (own), platform moderator (quantities only, disputes). */
    public static final String STOCK_TRACE = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','PLATFORM_MODERATOR')";
    /** Stock document register and PDF (vault 34 §9): warehouse roles, company finance (own); DRIVER — WZ of own trip (🗓️). */
    public static final String STOCK_DOC_PDF = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE')";
    /** Pick lists (vault 34 §9 {@code GET /inventory/pick-lists}): warehouse operator (supervisor inherits). */
    public static final String PICK_LIST = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Batch recall (vault 34 §8, DLG-304 "WSV OWN"): warehouse supervisor or the company owner, own company. */
    public static final String BATCH_RECALL = "hasAnyRole('WAREHOUSE_SUPERVISOR','COMPANY_ADMIN')";
    /** Rebalance approval. */
    public static final String REBALANCE_APPROVE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')";
    /** Picking list, ready for pickup, dock slots. */
    public static final String FULFILMENT = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Fulfilment / dock — read (dispatcher can look). */
    public static final String FULFILMENT_READ = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','LOGISTICS_OPERATOR')";

    /** Company products (WS-1) — write. */
    public static final String PRODUCT_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')";
    /** Accept or dismiss a mix-up hint (WS-1): approvers of stock documents and the company admin. */
    public static final String MIXUP_DECIDE = "hasAnyRole('WAREHOUSE_SUPERVISOR','COMPANY_FINANCE','COMPANY_ADMIN')";

    /** Read mix-up hints (WS-1): everybody who reads products, and those who may decide on them. */
    public static final String MIXUP_READ = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR','COMPANY_FINANCE')";

    /**
     * Company products (WS-1) — create only: the operator adds a product from the PZ line dialog (spec §5.5); update,
     * archive, restore, units and bounds stay {@link #PRODUCT_WRITE}.
     */
    public static final String PRODUCT_CREATE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR')";
    /** Putaway of a batch to a location (WS-1): the operator who has just received it moves it. */
    public static final String BATCH_MOVE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR')";

    /**
     * Company products (WS-1) — read. The sales manager and finance read the cards (not the cost fields: those are cut
     * from the response by {@code CostFieldsAdvice} for roles without 💰).
     */
    public static final String PRODUCT_READ = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR','SALES_MANAGER','COMPANY_FINANCE')";

    /** Trade (WS-2) — read counterparties, prices, orders: everybody who works with trade documents. */
    public static final String TRADE_READ = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR','SALES_MANAGER','PURCHASER','COMPANY_FINANCE')";
    /** Counterparties and their prices (WS-2) — write. */
    public static final String COUNTERPARTY_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER','PURCHASER')";
    /** Sales orders (WS-2) — write. */
    public static final String SALES_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER')";
    /** Purchase orders (WS-2) — write. */
    public static final String PURCHASE_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','PURCHASER')";
    /** Trade reports (WS-2). */
    public static final String TRADE_REPORT = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER','PURCHASER','COMPANY_FINANCE')";
    /** Purchase-order PDF (WS-2): prints prices. */
    public static final String PURCHASE_PDF = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','PURCHASER','COMPANY_FINANCE')";

    private Roles() {
    }
}
