import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import { productFixtures } from '@/api/warehouse/products';

import { reject } from './counterparties';
import { counterpartyFixtures, counterpartyPriceFixtures, priceListFixtures } from './fixtures';
import type {
  CounterpartyPriceInput,
  CounterpartyPriceView,
  PageResponse,
  PriceItemInput,
  PriceItemView,
  PriceListInput,
  PriceListRow,
  PriceListsQuery,
  PriceListView,
  ResolvedLine,
  ResolveRequest,
} from './types';

// ================================================================ Cenniki (SCR-T04, SCR-T05) and ceny kontrahenta
// `/api/v1/inventory/trade-price-lists`, `/counterparties/{id}/prices`, `/trade-prices/resolve` (TradePriceController,
// ResolveController).

const BASE = '/api/v1/inventory';
const norm = (value: string | null | undefined) => (value ?? '').trim();
const today = () => new Date().toISOString().slice(0, 10);

/** Net prices are 4 decimals; sums 2. */
export const roundPrice = (value: number) => Math.round(value * 10_000) / 10_000;

// ---------------------------------------------------------------- fixtures

const row = (list: PriceListView): PriceListRow => ({
  id: list.id,
  name: list.name,
  validFrom: list.validFrom,
  validTo: list.validTo,
  active: list.active,
  itemCount: list.items.length,
});

function searchFixture(params: Required<PriceListsQuery>): PageResponse<PriceListRow> {
  const needle = norm(params.q).toLowerCase();
  const all = priceListFixtures
    .all()
    .filter(
      l =>
        (params.status === 'ALL' || l.active === (params.status === 'ACTIVE')) &&
        (!needle || l.name.toLowerCase().includes(needle))
    )
    .map(row)
    .sort((a, b) => a.name.localeCompare(b.name, 'pl'));
  return {
    content: all.slice(params.page * params.size, params.page * params.size + params.size),
    page: params.page,
    size: params.size,
    totalElements: all.length,
    totalPages: Math.max(1, Math.ceil(all.length / params.size)),
  };
}

function checkTiers(
  tiers: Array<Pick<PriceItemInput, 'productId' | 'minQty' | 'netPrice'> & { validFrom?: string | null; validTo?: string | null }>
) {
  const seen = new Set<string>();
  tiers.forEach((tier, i) => {
    if (!productFixtures.find(p => p.id === tier.productId)) {
      throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
    }
    const minQty = tier.minQty ?? 1;
    if (!Number.isInteger(minQty) || minQty < 1) {
      throw reject(422, 'PRICE_QUANTITY_INVALID', 'minQty must be a positive whole number', {
        [`items[${i}].minQty`]: 'minQty must be at least 1',
      });
    }
    if (!(tier.netPrice > 0)) {
      throw reject(422, 'PRICE_TIER_INVALID', 'netPrice must be positive', {
        [`items[${i}].netPrice`]: 'netPrice must be positive',
      });
    }
    if (tier.validFrom && tier.validTo && tier.validTo < tier.validFrom) {
      throw reject(422, 'PRICE_PERIOD_INVALID', 'validTo is before validFrom', {
        [`items[${i}].validTo`]: 'validTo must not be before validFrom',
      });
    }
    const key = `${tier.productId}|${minQty}|${tier.validFrom ?? ''}`;
    if (seen.has(key)) {
      throw reject(422, 'PRICE_TIER_INVALID', 'Duplicate tier of the product', {
        [`items[${i}].minQty`]: 'Duplicate tier',
      });
    }
    seen.add(key);
  });
}

const toItemView = (item: PriceItemInput): PriceItemView => {
  const product = productFixtures.find(p => p.id === item.productId)!;
  return {
    productId: product.id,
    sku: product.sku,
    name: product.name,
    minQty: item.minQty ?? 1,
    netPrice: roundPrice(item.netPrice),
  };
};

function savePriceListFixture(id: string | undefined, input: PriceListInput): PriceListView {
  const existing = id ? priceListFixtures.find(l => l.id === id) : undefined;
  if (id && !existing) throw reject(404, 'PRICE_LIST_NOT_FOUND', 'Price list not found');
  const name = norm(input.name);
  if (!name) throw reject(400, 'VALIDATION_FAILED', 'name is required');
  if (input.validFrom && input.validTo && input.validTo < input.validFrom) {
    throw reject(422, 'PRICE_PERIOD_INVALID', 'validTo is before validFrom', {
      validTo: 'validTo must not be before validFrom',
    });
  }
  if (priceListFixtures.find(l => l.name.toLowerCase() === name.toLowerCase() && l.id !== existing?.id)) {
    throw reject(409, 'PRICE_LIST_NAME_EXISTS', `A price list named ${name} already exists`);
  }
  checkTiers(input.items);
  return priceListFixtures.upsert(
    {
      id: existing?.id ?? fixtureId('pl'),
      name,
      validFrom: input.validFrom || null,
      validTo: input.validTo || null,
      active: input.active ?? existing?.active ?? true,
      items: input.items.map(toItemView),
    },
    l => l.id
  );
}

function saveCounterpartyPricesFixture(
  counterpartyId: string,
  input: CounterpartyPriceInput[]
): CounterpartyPriceView[] {
  if (!counterpartyFixtures.find(c => c.id === counterpartyId)) {
    throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  }
  checkTiers(input);
  const prices = input.map<CounterpartyPriceView>(p => ({
    ...toItemView(p),
    validFrom: p.validFrom || null,
    validTo: p.validTo || null,
  }));
  counterpartyPriceFixtures.upsert({ counterpartyId, prices }, r => r.counterpartyId);
  return prices;
}

type Tier = { minQty: number; netPrice: number; validFrom?: string | null; validTo?: string | null };

/** The tier with the highest `minQty` that the quantity reaches and the date covers (`PriceResolver.pick`). */
function pickTier(tiers: Tier[], baseQuantity: number, date: string): Tier | undefined {
  return tiers
    .filter(
      t =>
        t.minQty <= baseQuantity &&
        (!t.validFrom || t.validFrom <= date) &&
        (!t.validTo || t.validTo >= date)
    )
    .sort((a, b) => b.minQty - a.minQty)[0];
}

export function resolveFixture(request: ResolveRequest): ResolvedLine[] {
  const date = request.date || today();
  const counterparty = request.counterpartyId
    ? counterpartyFixtures.find(c => c.id === request.counterpartyId)
    : undefined;
  if (request.counterpartyId && !counterparty) {
    throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  }
  const discountPct = counterparty?.discountPct ?? 0;
  const list = counterparty?.priceListId ? priceListFixtures.find(l => l.id === counterparty.priceListId) : undefined;
  const listCovers = Boolean(
    list && list.active && (!list.validFrom || list.validFrom <= date) && (!list.validTo || list.validTo >= date)
  );
  const own = counterpartyPriceFixtures.find(r => r.counterpartyId === counterparty?.id)?.prices ?? [];
  const discounted = (price: number) => roundPrice(price * (1 - discountPct / 100));

  return request.lines.map<ResolvedLine>(line => {
    const product = productFixtures.find(p => p.id === line.productId);
    if (!product) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
    const unit = norm(line.unit) || product.baseUnit;
    const baseQuantity = line.quantity; // additional units are not modelled in the demo data
    const individual = pickTier(own.filter(p => p.productId === product.id), baseQuantity, date);
    const listed = listCovers
      ? pickTier(list!.items.filter(i => i.productId === product.id), baseQuantity, date)
      : undefined;
    const common = {
      productId: product.id,
      unit,
      quantity: line.quantity,
      baseQuantity,
      vatRate: product.vatRate,
      unitCost: product.unitCost,
      belowCost: false,
    };
    const finish = (unitNetPrice: number | null, priceSource: ResolvedLine['priceSource'], discount: number) => ({
      ...common,
      unitNetPrice,
      priceSource,
      discountPct: discount,
      belowCost: unitNetPrice !== null && product.unitCost != null ? unitNetPrice < product.unitCost : false,
    });
    if (individual) return finish(roundPrice(individual.netPrice), 'INDIVIDUAL', 0);
    if (listed) return finish(discounted(listed.netPrice), 'PRICE_LIST', discountPct);
    if (product.salePriceNet != null) return finish(discounted(product.salePriceNet), 'BASE', discountPct);
    return finish(null, 'MANUAL', discountPct);
  });
}

// ---------------------------------------------------------------- invalidation

/** A price list changed: lists and cards refetch, and so does everything resolved from them. */
export function invalidatePriceScreens(
  queryClient: QueryClient,
  tenant: Parameters<typeof queryKeys.trade.priceLists>[0]
) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.priceLists(tenant) }),
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.counterpartyPrices(tenant) }),
    queryClient.invalidateQueries({ queryKey: queryKeys.trade.counterparties(tenant) }),
  ]);
}

// ---------------------------------------------------------------- queries

export function usePriceListsQuery(params: PriceListsQuery = {}, options: { enabled?: boolean } = {}) {
  const tenant = useTenantId();
  const normalized: Required<PriceListsQuery> = {
    q: norm(params.q),
    status: params.status ?? 'ACTIVE',
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  return useQuery({
    enabled: options.enabled ?? true,
    queryKey: [...queryKeys.trade.priceLists(tenant), 'list', normalized],
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<PriceListRow>> => {
      if (!fixturesEnabled()) {
        return http<PageResponse<PriceListRow>>(`${BASE}/trade-price-lists`, {
          query: {
            q: normalized.q || undefined,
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

export function usePriceListQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.trade.priceLists(tenant), 'detail', id],
    queryFn: async (): Promise<PriceListView | null> => {
      if (!fixturesEnabled()) {
        return http<PriceListView>(`${BASE}/trade-price-lists/${encodeURIComponent(id!)}`);
      }
      return fixtureResponse(() => priceListFixtures.find(l => l.id === id) ?? null);
    },
  });
}

/** Individual prices of a counterparty (the screen edits the whole set). */
export function useCounterpartyPricesQuery(counterpartyId: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(counterpartyId),
    queryKey: [...queryKeys.trade.counterpartyPrices(tenant), counterpartyId],
    queryFn: async (): Promise<CounterpartyPriceView[]> => {
      if (!fixturesEnabled()) {
        return http<CounterpartyPriceView[]>(`${BASE}/counterparties/${encodeURIComponent(counterpartyId!)}/prices`);
      }
      return fixtureResponse(
        () => counterpartyPriceFixtures.find(r => r.counterpartyId === counterpartyId)?.prices ?? []
      );
    },
  });
}

// ---------------------------------------------------------------- mutations

/** Create (no `id`) or update (`id`: the tier set is replaced as sent) a price list. */
export function useSavePriceList() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, ...body }: PriceListInput & { id?: string }): Promise<PriceListView> => {
      if (!fixturesEnabled()) {
        return http<PriceListView>(
          id ? `${BASE}/trade-price-lists/${encodeURIComponent(id)}` : `${BASE}/trade-price-lists`,
          { method: id ? 'PUT' : 'POST', body }
        );
      }
      return fixtureResponse(() => savePriceListFixture(id, body));
    },
    onSuccess: () => invalidatePriceScreens(queryClient, tenant),
  });
}

export function useArchivePriceList() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<PriceListView> => {
      if (!fixturesEnabled()) {
        return http<PriceListView>(`${BASE}/trade-price-lists/${encodeURIComponent(id)}/archive`, {
          method: 'POST',
        });
      }
      return fixtureResponse(() => {
        if (!priceListFixtures.find(l => l.id === id)) {
          throw reject(404, 'PRICE_LIST_NOT_FOUND', 'Price list not found');
        }
        return priceListFixtures.update(
          l => l.id === id,
          l => ({ ...l, active: false })
        )!;
      });
    },
    onSuccess: () => invalidatePriceScreens(queryClient, tenant),
  });
}

/** `PUT /counterparties/{id}/prices`: the list is the whole truth; periods of different tiers may overlap. */
export function useSaveCounterpartyPrices() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({
      counterpartyId,
      prices,
    }: {
      counterpartyId: string;
      prices: CounterpartyPriceInput[];
    }): Promise<CounterpartyPriceView[]> => {
      if (!fixturesEnabled()) {
        return http<CounterpartyPriceView[]>(
          `${BASE}/counterparties/${encodeURIComponent(counterpartyId)}/prices`,
          { method: 'PUT', body: prices }
        );
      }
      return fixtureResponse(() => saveCounterpartyPricesFixture(counterpartyId, prices));
    },
    onSuccess: () => invalidatePriceScreens(queryClient, tenant),
  });
}

/**
 * `POST /trade-prices/resolve`: price, source, discount, VAT rate and (cost roles only) cost of order lines.
 * Used by the order editors; a mutation because it is called on demand with the lines typed so far.
 */
export function useResolvePrices() {
  return useMutation({
    mutationFn: async (request: ResolveRequest): Promise<ResolvedLine[]> => {
      if (!fixturesEnabled()) {
        return http<ResolvedLine[]>(`${BASE}/trade-prices/resolve`, { method: 'POST', body: request });
      }
      return fixtureResponse(() => resolveFixture(request));
    },
  });
}
