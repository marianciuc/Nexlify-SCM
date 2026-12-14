import { FINANCE_ROUTES } from '@/workspaces/finance-menu';

/** Paths of the Finanse screens (`/supplier/inventory/finance/…`); ids are encoded, numbers contain slashes. */
export const FINANCE_PATHS = {
  ...FINANCE_ROUTES,
  register: (id: string) => `${FINANCE_ROUTES.cash}/${encodeURIComponent(id)}`,
  payment: (id: string) => `${FINANCE_ROUTES.payments}/${encodeURIComponent(id)}`,
  counterparty: (id: string) => `${FINANCE_ROUTES.settlements}/${encodeURIComponent(id)}`,
  purchaseInvoice: (id: string) => `${FINANCE_ROUTES.purchaseInvoices}/${encodeURIComponent(id)}`,
} as const;
