/**
 * Central query-key factory (note 14 §5). Keys are scoped by tenant so switching company never shows
 * another company's cache. Invalidate by prefix, e.g. `queryKeys.orders.all(tenant)`.
 */
type Tenant = string | undefined;

export const queryKeys = {
  orders: {
    all: (tenant: Tenant) => ['orders', tenant] as const,
  },
  claims: {
    all: (tenant: Tenant) => ['claims', tenant] as const,
  },
  catalog: {
    categories: (tenant: Tenant) => ['categories', tenant] as const,
    brands: (tenant: Tenant) => ['brands', tenant] as const,
    manufacturers: (tenant: Tenant) => ['manufacturers', tenant] as const,
    inventory: (tenant: Tenant) => ['inventory', tenant] as const,
    inventorySource: (tenant: Tenant) => ['inventory-source', tenant] as const,
    pricingContracts: (tenant: Tenant) => ['pricing-contracts', tenant] as const,
    pricingContract: (tenant: Tenant, id: string) => ['pricing-contract', tenant, id] as const,
  },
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
  },
  rfq: {
    all: (tenant: Tenant) => ['rfqs', tenant] as const,
    openBoard: (tenant: Tenant) => ['rfqs', tenant, 'open-board'] as const,
    detail: (tenant: Tenant, id: string) => ['rfqs', tenant, 'detail', id] as const,
  },
  logistics: {
    shipments: (tenant: Tenant) => ['shipments', tenant] as const,
    trips: (tenant: Tenant) => ['trips', tenant] as const,
    ecmr: (tenant: Tenant) => ['ecmr', tenant] as const,
    fleet: (tenant: Tenant) => ['fleet', tenant] as const,
  },
  billing: {
    invoices: (tenant: Tenant) => ['invoices', tenant] as const,
  },
  analytics: {
    kpis: (tenant: Tenant) => ['analytics-kpis', tenant] as const,
  },
  users: {
    kybApplications: () => ['kyb-applications'] as const,
    tenants: () => ['tenants'] as const,
  },
  audit: {
    deadLetters: () => ['dead-letters'] as const,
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
