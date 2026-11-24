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
  notifications: {
    all: (userId: string | undefined) => ['notifications', userId] as const,
  },
} as const;
