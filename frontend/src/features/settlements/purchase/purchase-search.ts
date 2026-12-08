import type { PurchaseInvoicesParams, PurchasePaymentStatus } from '@/api/billing/settlements-types';

/** The filters of SCR-F07 as they live in the URL; `page` is 1-based. */
export interface PurchaseSearch {
  paymentStatus?: Exclude<PurchasePaymentStatus, 'NOT_APPLICABLE'>;
  overdue?: boolean;
  counterpartyId?: string;
  /** Issue date range, `YYYY-MM-DD`; `to` is never before `from`. */
  from?: string;
  to?: string;
  q?: string;
  page?: number;
}

export const PURCHASE_PAGE_SIZE = 20;
export const PAYMENT_STATUS_FILTERS: Array<Exclude<PurchasePaymentStatus, 'NOT_APPLICABLE'>> = ['UNPAID', 'PARTIALLY_PAID', 'PAID', 'TO_REFUND'];
const DAY = /^\d{4}-\d{2}-\d{2}$/;
const text = (value: unknown, max: number): string | undefined => (typeof value === 'string' && value.trim() !== '' ? value.trim().slice(0, max) : undefined);

/** Router `validateSearch`: only known values reach the API; a range that ends before it starts loses its end. */
export function parsePurchaseSearch(raw: Record<string, unknown>): PurchaseSearch {
  const page = Number(raw.page);
  const from = typeof raw.from === 'string' && DAY.test(raw.from) ? raw.from : undefined;
  const to = typeof raw.to === 'string' && DAY.test(raw.to) && !(from && raw.to < from) ? raw.to : undefined;
  const search: PurchaseSearch = {
    paymentStatus: PAYMENT_STATUS_FILTERS.find(s => s === raw.paymentStatus),
    overdue: raw.overdue === true || raw.overdue === 'true' ? true : undefined,
    counterpartyId: text(raw.counterpartyId, 64),
    from,
    to,
    q: text(raw.q, 100),
    page: Number.isInteger(page) && page > 1 ? page : undefined,
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as PurchaseSearch;
}

/** The filter without paging. */
export function purchaseFilterOf(search: PurchaseSearch): Omit<PurchaseInvoicesParams, 'page' | 'size'> {
  return Object.fromEntries(Object.entries(search).filter(([key]) => key !== 'page')) as Omit<PurchaseInvoicesParams, 'page' | 'size'>;
}

export const hasPurchaseFilter = (search: PurchaseSearch): boolean => Object.keys(purchaseFilterOf(search)).length > 0;
