/**
 * Central query-key factory (note 14 §5). Keys are scoped by tenant so switching company never shows
 * another company's cache. Invalidate by prefix, e.g. `queryKeys.purchasing.orders(tenant)`.
 */
type Tenant = string | undefined;

export const queryKeys = {
  warehouse: {
    transfers: (tenant: Tenant) => ['warehouse-transfers', tenant] as const,
    stock: (tenant: Tenant) => ['warehouse-stock', tenant] as const,
    fulfillment: (tenant: Tenant) => ['warehouse-fulfillment', tenant] as const,
    loading: (tenant: Tenant) => ['warehouse-loading', tenant] as const,
    warehouses: (tenant: Tenant) => ['warehouse-warehouses', tenant] as const,
    batches: (tenant: Tenant) => ['warehouse-batches', tenant] as const,
    documents: (tenant: Tenant) => ['warehouse-documents', tenant] as const,
    stocktakes: (tenant: Tenant) => ['warehouse-stocktakes', tenant] as const,
    transferOrders: (tenant: Tenant) => ['warehouse-transfer-orders', tenant] as const,
    rebalance: (tenant: Tenant) => ['warehouse-rebalance', tenant] as const,
    products: (tenant: Tenant) => ['warehouse-products', tenant] as const,
    units: (tenant: Tenant) => ['warehouse-units', tenant] as const,
    mixups: (tenant: Tenant) => ['warehouse-mixups', tenant] as const,
    openingStock: (tenant: Tenant) => ['warehouse-opening-stock', tenant] as const,
    locations: (tenant: Tenant, warehouseId?: string) =>
      warehouseId === undefined
        ? (['warehouse-locations', tenant] as const)
        : (['warehouse-locations', tenant, warehouseId] as const),
  },
  /** Direct sales and purchases (WS-2): every key starts with `['trade', tenant, …]`. */
  trade: {
    all: (tenant: Tenant) => ['trade', tenant] as const,
    counterparties: (tenant: Tenant) => ['trade', tenant, 'counterparties'] as const,
    priceLists: (tenant: Tenant) => ['trade', tenant, 'price-lists'] as const,
    counterpartyPrices: (tenant: Tenant) => ['trade', tenant, 'counterparty-prices'] as const,
    salesOrders: (tenant: Tenant) => ['trade', tenant, 'sales-orders'] as const,
    purchaseOrders: (tenant: Tenant) => ['trade', tenant, 'purchase-orders'] as const,
    reports: (tenant: Tenant) => ['trade', tenant, 'reports'] as const,
  },
  platform: {
    kybCases: () => ['platform', 'kyb-cases'] as const,
    kybCase: (id: string) => ['platform', 'kyb-cases', id] as const,
    kybStats: () => ['platform', 'kyb-stats'] as const,
    proposals: () => ['platform', 'proposals'] as const,
    proposal: (id: string) => ['platform', 'proposals', id] as const,
    moderationStats: () => ['platform', 'moderation-stats'] as const,
    categoryOptions: () => ['platform', 'category-options'] as const,
  },
  /** Buyer purchase flow PF-01 (catalog → cart → checkout → orders → payments). */
  purchasing: {
    /** Every tenant: the buyer and seller projections of the same orders (invalidate after cross-role actions). */
    root: ['purchasing'] as const,
    all: (tenant: Tenant) => ['purchasing', tenant] as const,
    catalog: (tenant: Tenant, filters: object) => ['purchasing', tenant, 'catalog', filters] as const,
    product: (tenant: Tenant, id: string) => ['purchasing', tenant, 'product', id] as const,
    offers: (tenant: Tenant, ids: string[]) => ['purchasing', tenant, 'offers', ids] as const,
    locations: (tenant: Tenant) => ['purchasing', tenant, 'locations'] as const,
    quote: (tenant: Tenant, input: object) => ['purchasing', tenant, 'quote', input] as const,
    orders: (tenant: Tenant) => ['purchasing', tenant, 'orders'] as const,
    order: (tenant: Tenant, id: string) => ['purchasing', tenant, 'orders', id] as const,
    checkoutGroup: (tenant: Tenant, id: string) => ['purchasing', tenant, 'orders', 'group', id] as const,
    tracking: (tenant: Tenant, orderId: string) => ['purchasing', tenant, 'orders', orderId, 'tracking'] as const,
    payment: (tenant: Tenant, id: string) => ['purchasing', tenant, 'payments', id] as const,
  },
  notifications: {
    all: (userId: string | undefined) => ['notifications', userId] as const,
  },
} as const;
