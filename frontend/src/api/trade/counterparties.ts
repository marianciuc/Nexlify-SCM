import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import {
  counterpartyFixtures,
  counterpartySummaryFixtures,
  priceListFixtures,
  REGISTRY_FIXTURES,
} from './fixtures';
import type {
  CounterpartiesQuery,
  CounterpartyInput,
  CounterpartySummary,
  CounterpartyView,
  PageResponse,
  RegistryLookupView,
} from './types';

// ================================================================ Kontrahenci (SCR-T01 … SCR-T03)
// `/api/v1/inventory/counterparties` (CounterpartyController, CounterpartySummaryController).

const BASE = '/api/v1/inventory/counterparties';

export const reject = (
  status: number,
  code: string,
  detail: string,
  fields: Record<string, string> = {}
) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, code, message })),
  });

const norm = (value: string | null | undefined) => (value ?? '').trim();

// ---------------------------------------------------------------- NIP

const NIP_WEIGHTS = [6, 5, 7, 2, 3, 4, 5, 6, 7];

/** Digits only, without a leading `PL` and dashes — the form the backend stores (`Nip.normalize`). */
export function normalizeNip(raw: string | null | undefined): string | null {
  if (!raw || !raw.trim()) return null;
  let value = raw.replace(/\s/g, '');
  if (/^pl/i.test(value)) value = value.slice(2);
  value = value.replace(/-/g, '');
  return value || null;
}

/** Ten digits, weighted sum (6 5 7 2 3 4 5 6 7) mod 11 equals the last digit (`Nip.isValid`). */
export function isValidNip(nip: string): boolean {
  if (!/^\d{10}$/.test(nip)) return false;
  const digits = [...nip].map(Number);
  const sum = NIP_WEIGHTS.reduce((acc, weight, i) => acc + weight * digits[i]!, 0) % 11;
  return sum !== 10 && sum === digits[9];
}

// ---------------------------------------------------------------- fixtures

function searchFixture(params: Required<CounterpartiesQuery>): PageResponse<CounterpartyView> {
  const needle = norm(params.q).toLowerCase();
  const all = counterpartyFixtures
    .all()
    .filter(
      c =>
        (params.status === 'ALL' || c.status === params.status) &&
        (!params.kind || (params.kind === 'CUSTOMER' ? c.isCustomer : c.isSupplier)) &&
        (!needle ||
          c.name.toLowerCase().includes(needle) ||
          (c.shortName ?? '').toLowerCase().includes(needle) ||
          (c.nip ?? '').includes(needle.replace(/\D/g, '') || '\u0000'))
    )
    .sort((a, b) => a.name.localeCompare(b.name, 'pl'));
  return {
    content: all.slice(params.page * params.size, params.page * params.size + params.size),
    page: params.page,
    size: params.size,
    totalElements: all.length,
    totalPages: Math.max(1, Math.ceil(all.length / params.size)),
  };
}

function saveFixture(id: string | undefined, input: CounterpartyInput): CounterpartyView {
  const existing = id ? counterpartyFixtures.find(c => c.id === id) : undefined;
  if (id && !existing) throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  const name = norm(input.name);
  if (!name) throw reject(400, 'VALIDATION_FAILED', 'name is required');
  const isCustomer = input.isCustomer ?? false;
  const isSupplier = input.isSupplier ?? false;
  if (!isCustomer && !isSupplier) {
    throw reject(422, 'COUNTERPARTY_KIND_REQUIRED', 'A counterparty must be a customer, a supplier or both');
  }
  const nip = normalizeNip(input.nip);
  if (nip && !isValidNip(nip)) {
    throw reject(422, 'COUNTERPARTY_NIP_INVALID', `NIP check digit or length is invalid: ${nip}`, {
      nip: 'NIP must have 10 digits and a valid check digit',
    });
  }
  if (nip && counterpartyFixtures.find(c => c.nip === nip && c.id !== existing?.id)) {
    throw reject(409, 'COUNTERPARTY_NIP_EXISTS', `A counterparty with NIP ${nip} already exists`);
  }
  const priceListId = norm(input.priceListId) || null;
  if (priceListId && !priceListFixtures.find(l => l.id === priceListId)) {
    throw reject(404, 'PRICE_LIST_NOT_FOUND', 'Price list not found');
  }
  const now = new Date().toISOString();
  const text = (value: string | null | undefined) => norm(value) || null;
  const saved: CounterpartyView = {
    id: existing?.id ?? fixtureId('cp'),
    name,
    shortName: text(input.shortName),
    nip,
    regon: text(input.regon),
    krs: text(input.krs),
    street: text(input.street),
    postalCode: text(input.postalCode),
    city: text(input.city),
    country: norm(input.country).toUpperCase() || 'PL',
    email: text(input.email),
    phone: text(input.phone),
    isCustomer,
    isSupplier,
    paymentTermDays: input.paymentTermDays ?? 14,
    discountPct: input.discountPct ?? null,
    priceListId,
    note: text(input.note),
    status: existing?.status ?? 'ACTIVE',
    vatStatus: existing?.vatStatus ?? null,
    registryCheckedAt: existing?.registryCheckedAt ?? null,
    platformCompanyName: existing?.platformCompanyName ?? null,
    createdAt: existing?.createdAt ?? now,
    updatedAt: now,
  };
  return counterpartyFixtures.upsert(saved, c => c.id);
}

function lookupFixture(raw: string): RegistryLookupView {
  const nip = normalizeNip(raw);
  if (!nip || !isValidNip(nip)) {
    throw reject(422, 'COUNTERPARTY_NIP_INVALID', `NIP check digit or length is invalid: ${nip ?? ''}`, {
      nip: 'NIP must have 10 digits and a valid check digit',
    });
  }
  const known = REGISTRY_FIXTURES[nip];
  const base: RegistryLookupView = known ?? {
    result: 'NOT_FOUND',
    warning: null,
    mode: 'MOCK',
    name: null,
    street: null,
    postalCode: null,
    city: null,
    regon: null,
    krs: null,
    vatStatus: null,
    alreadyInDirectory: false,
    existingCounterpartyId: null,
  };
  const inDirectory = counterpartyFixtures.find(c => c.nip === nip);
  return { ...base, alreadyInDirectory: Boolean(inDirectory), existingCounterpartyId: inDirectory?.id ?? null };
}

function summaryFixture(id: string): CounterpartySummary {
  if (!counterpartyFixtures.find(c => c.id === id)) {
    throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  }
  return (
    counterpartySummaryFixtures.find(s => s.counterpartyId === id) ?? {
      counterpartyId: id,
      openSalesOrders: 0,
      openPurchaseOrders: 0,
      turnoverNet12m: 0,
      lastDocuments: [],
      lastOrders: [],
    }
  );
}

// ---------------------------------------------------------------- invalidation

/** A counterparty changed: its list, card and summary refetch, and so do the documents that print its name. */
export function invalidateCounterpartyScreens(
  queryClient: QueryClient,
  tenant: Parameters<typeof queryKeys.trade.counterparties>[0]
) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.counterparties(tenant) }),
    queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.documents(tenant) }),
    // orders print the counterparty's name (a rename or an archive shows in lists and cards of orders)
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.salesOrders(tenant) }),
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.purchaseOrders(tenant) }),
  ]);
}

// ---------------------------------------------------------------- queries

export function useCounterpartiesQuery(
  params: CounterpartiesQuery = {},
  options: { enabled?: boolean } = {}
) {
  const tenant = useTenantId();
  const normalized: Required<CounterpartiesQuery> = {
    q: norm(params.q),
    kind: params.kind ?? '',
    status: params.status ?? 'ACTIVE',
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  return useQuery({
    enabled: options.enabled ?? true,
    queryKey: [...queryKeys.trade.counterparties(tenant), 'list', normalized],
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<CounterpartyView>> => {
      if (!fixturesEnabled()) {
        return http<PageResponse<CounterpartyView>>(BASE, {
          query: {
            q: normalized.q || undefined,
            kind: normalized.kind || undefined,
            status: normalized.status,
            page: normalized.page,
            size: normalized.size,
          },
        });
      }
      return fixtureResponse(() => searchFixture(normalized));
    },
  });
}

export function useCounterpartyQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.trade.counterparties(tenant), 'detail', id],
    queryFn: async (): Promise<CounterpartyView | null> => {
      if (!fixturesEnabled()) return http<CounterpartyView>(`${BASE}/${encodeURIComponent(id!)}`);
      return fixtureResponse(() => counterpartyFixtures.find(c => c.id === id) ?? null);
    },
  });
}

/** Card summary: open orders, 12-month turnover (absent for an operator), last documents and orders. */
export function useCounterpartySummaryQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.trade.counterparties(tenant), 'summary', id],
    queryFn: async (): Promise<CounterpartySummary> => {
      if (!fixturesEnabled()) return http<CounterpartySummary>(`${BASE}/${encodeURIComponent(id!)}/summary`);
      return fixtureResponse(() => summaryFixture(id!));
    },
  });
}

// ---------------------------------------------------------------- mutations

/** Create (no `id`) or update (`id`, a full replace) a counterparty. */
export function useSaveCounterparty() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, ...body }: CounterpartyInput & { id?: string }): Promise<CounterpartyView> => {
      if (!fixturesEnabled()) {
        return http<CounterpartyView>(id ? `${BASE}/${encodeURIComponent(id)}` : BASE, {
          method: id ? 'PUT' : 'POST',
          body,
        });
      }
      return fixtureResponse(() => saveFixture(id, body));
    },
    onSuccess: () => invalidateCounterpartyScreens(queryClient, tenant),
  });
}

function useStatusMutation(action: 'archive' | 'restore') {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<CounterpartyView> => {
      if (!fixturesEnabled()) {
        return http<CounterpartyView>(`${BASE}/${encodeURIComponent(id)}/${action}`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const found = counterpartyFixtures.find(c => c.id === id);
        if (!found) throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
        return counterpartyFixtures.update(
          c => c.id === id,
          c => ({ ...c, status: action === 'archive' ? 'ARCHIVED' : 'ACTIVE' })
        )!;
      });
    },
    onSuccess: () => invalidateCounterpartyScreens(queryClient, tenant),
  });
}

export const useArchiveCounterparty = () => useStatusMutation('archive');
export const useRestoreCounterparty = () => useStatusMutation('restore');

/**
 * `GET /counterparties/lookup?nip=` — always 200 with a `result` and a `warning`; only an invalid NIP is an error
 * (422 `COUNTERPARTY_NIP_INVALID`). A mutation because it runs on a button click, not on mount.
 */
export function useRegistryLookup() {
  return useMutation({
    mutationFn: async (nip: string): Promise<RegistryLookupView> => {
      if (!fixturesEnabled()) return http<RegistryLookupView>(`${BASE}/lookup`, { query: { nip } });
      return fixtureResponse(() => lookupFixture(nip));
    },
  });
}
