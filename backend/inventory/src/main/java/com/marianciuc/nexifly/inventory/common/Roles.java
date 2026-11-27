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
    /** PZ, WZ, MM, stocktake lines (operator level). */
    public static final String STOCK_DOC_WRITE = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Landed costs, PZK, RW, PW, reversal, stocktake approval (supervisor level). */
    public static final String STOCK_DOC_APPROVE = "hasAnyRole('WAREHOUSE_SUPERVISOR','COMPANY_FINANCE')";
    /** Rebalance approval. */
    public static final String REBALANCE_APPROVE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')";
    /** Picking list, ready for pickup, dock slots. */
    public static final String FULFILMENT = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR')";
    /** Fulfilment / dock — read (dispatcher can look). */
    public static final String FULFILMENT_READ = "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','LOGISTICS_OPERATOR')";

    private Roles() {
    }
}
