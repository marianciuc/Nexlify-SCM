import type { PaymentDirection, PaymentJournalFilter, PaymentMethodKind, PaymentRecordStatus } from '@/api/billing/settlements-types';

/** The journal's filters as they live in the URL (`/finance/payments?direction=IN&page=2`); `page` is 1-based. */
export interface PaymentsSearch {
  from?: string;
  to?: string;
  direction?: PaymentDirection;
  method?: PaymentMethodKind;
  registerId?: string;
  counterpartyId?: string;
  status?: PaymentRecordStatus;
  unallocatedOnly?: boolean;
  q?: string;
  page?: number;
}

export const JOURNAL_PAGE_SIZE = 20;

const DIRECTIONS: PaymentDirection[] = ['IN', 'OUT'];
const METHODS: PaymentMethodKind[] = ['CASH', 'BANK_TRANSFER', 'CARD', 'OTHER'];
const STATUSES: PaymentRecordStatus[] = ['POSTED', 'CANCELLED'];
const DAY = /^\d{4}-\d{2}-\d{2}$/;

const oneOf = <T extends string>(allowed: readonly T[], value: unknown): T | undefined => (allowed.includes(value as T) ? (value as T) : undefined);
const text = (value: unknown, max: number): string | undefined => (typeof value === 'string' && value.trim() !== '' ? value.trim().slice(0, max) : undefined);

/** Router `validateSearch`: keeps only known, well-formed values (a hand-edited URL never reaches the API as junk). */
export function parsePaymentsSearch(raw: Record<string, unknown>): PaymentsSearch {
  const page = Number(raw.page);
  const search: PaymentsSearch = {
    from: typeof raw.from === 'string' && DAY.test(raw.from) ? raw.from : undefined,
    to: typeof raw.to === 'string' && DAY.test(raw.to) ? raw.to : undefined,
    direction: oneOf(DIRECTIONS, raw.direction),
    method: oneOf(METHODS, raw.method),
    registerId: text(raw.registerId, 64),
    counterpartyId: text(raw.counterpartyId, 64),
    status: oneOf(STATUSES, raw.status),
    unallocatedOnly: raw.unallocatedOnly === true || raw.unallocatedOnly === 'true' ? true : undefined,
    q: text(raw.q, 100),
    page: Number.isInteger(page) && page > 1 ? page : undefined,
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as PaymentsSearch;
}

/** The filter without paging: what the CSV export takes. */
export function journalFilterOf(search: PaymentsSearch): Omit<PaymentJournalFilter, 'page' | 'size'> {
  const filter = {
    from: search.from,
    to: search.to,
    direction: search.direction,
    method: search.method,
    registerId: search.registerId,
    counterpartyId: search.counterpartyId,
    status: search.status,
    unallocatedOnly: search.unallocatedOnly,
    q: search.q,
  };
  return Object.fromEntries(Object.entries(filter).filter(([, v]) => v !== undefined && v !== '')) as Omit<PaymentJournalFilter, 'page' | 'size'>;
}

export const hasJournalFilter = (search: PaymentsSearch): boolean => Object.keys(journalFilterOf(search)).length > 0;
