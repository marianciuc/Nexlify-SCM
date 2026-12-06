import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

// ================================================================ Podpowiedzi przesortów (SCR-323)
// `inventory/mixup` (MixupController): hints that two products were swapped. A hint decides nothing by itself:
// accepting one only marks the pair; posting the stocktake books it as linked INW lines (reason STOCKTAKE_MIXUP).

export type MixupSource =
  | 'STOCKTAKE'
  | 'ISSUE_REFUSED'
  | 'REPEATED_PAIR'
  | 'MIRRORED_USAGE'
  | 'RECEIPT_ERROR';
export const MIXUP_SOURCES: MixupSource[] = [
  'STOCKTAKE',
  'ISSUE_REFUSED',
  'REPEATED_PAIR',
  'MIRRORED_USAGE',
  'RECEIPT_ERROR',
];
export type MixupStatus = 'NEW' | 'ACCEPTED' | 'DISMISSED';
export const MIXUP_STATUSES: MixupStatus[] = ['NEW', 'ACCEPTED', 'DISMISSED'];

/**
 * `MixupDtos.HintView`; the record is serialised with NON_NULL, so `stocktakeId`, `decidedBy` and `decidedAt`
 * are absent (not null) until they exist: hints of the nightly job have no stocktake.
 */
export interface MixupHint {
  id: string;
  source: MixupSource;
  stocktakeId?: string;
  /** `INW/SZC1/2026/12/0003`, `stocktakeStartedAt` (ISO) and `stocktakePostedAt` (only once posted): of the stocktake's hints. */
  stocktakeNumber?: string;
  stocktakeStartedAt?: string;
  stocktakePostedAt?: string;
  warehouseId: string;
  warehouseCode: string;
  shortageProductId: string;
  shortageProductName: string;
  surplusProductId: string;
  surplusProductName: string;
  shortageQty: number;
  surplusQty: number;
  /** 0..1 similarity of the two products. */
  score: number;
  /** Decimal string in PLN: the value that would be written off or on if the pair were left as counted. */
  valueDiff?: string;
  status: MixupStatus;
  decidedBy?: string;
  decidedAt?: string;
  createdAt: string;
  /** false = decided, or its stocktake is posted: history without actions (the server decides, not the client). */
  decidable: boolean;
}

const BASE = '/api/v1/inventory';

const reject = (status: number, code: string, detail: string) => new ApiError({ status, code, detail });

const INITIAL_HINTS: MixupHint[] = [
  {
    id: 'hint-1',
    source: 'REPEATED_PAIR',
    warehouseId: 'SZC1',
    warehouseCode: 'SZC1',
    shortageProductId: 'prd-tasma',
    shortageProductName: 'Taśma pakowa 48 mm × 66 m, brązowa',
    surplusProductId: 'prd-tasma-clear',
    surplusProductName: 'Taśma pakowa 48 mm × 66 m, przezroczysta',
    shortageQty: 4,
    surplusQty: 4,
    score: 0.87,
    valueDiff: '0.00',
    status: 'NEW',
    decidable: true,
    createdAt: '2026-12-05T03:15:00Z',
  },
  {
    id: 'hint-2',
    source: 'ISSUE_REFUSED',
    warehouseId: 'SZC1',
    warehouseCode: 'SZC1',
    shortageProductId: 'prd-folia',
    shortageProductName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    surplusProductId: 'prd-folia-20',
    surplusProductName: 'Folia stretch 23 µm, 500 mm, 2,0 kg',
    shortageQty: 12,
    surplusQty: 30,
    score: 0.66,
    valueDiff: '-75.50',
    status: 'NEW',
    decidable: true,
    createdAt: '2026-12-04T03:15:00Z',
  },
];

export const mixupFixtures = createFixtureCollection<MixupHint>(() => INITIAL_HINTS);

export interface MixupFilters {
  status?: MixupStatus | '';
  warehouseId?: string;
}

/** `GET /mixup-hints?status=&warehouseId=` (PRODUCT_READ). */
export function useMixupHintsQuery(filters: MixupFilters = {}) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.mixups(tenant), 'list', filters.status ?? '', filters.warehouseId ?? ''],
    queryFn: async (): Promise<MixupHint[]> => {
      if (!fixturesEnabled()) {
        return http<MixupHint[]>(`${BASE}/mixup-hints`, {
          query: { status: filters.status || undefined, warehouseId: filters.warehouseId },
        });
      }
      return fixtureResponse(() =>
        mixupFixtures
          .all()
          .filter(h => !filters.status || h.status === filters.status)
          .filter(h => !filters.warehouseId || h.warehouseId === filters.warehouseId)
      );
    },
  });
}

/** `GET /stocktakes/{id}/mixup-hints`: builds the pairs not known yet for the stocktake and returns all of them. */
export function useStocktakeMixupHintsQuery(stocktakeId: string | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(stocktakeId) && enabled,
    queryKey: [...queryKeys.warehouse.mixups(tenant), 'stocktake', stocktakeId ?? ''],
    queryFn: async (): Promise<MixupHint[]> => {
      if (!fixturesEnabled()) {
        return http<MixupHint[]>(`${BASE}/stocktakes/${encodeURIComponent(stocktakeId!)}/mixup-hints`);
      }
      return fixtureResponse(() => mixupFixtures.all().filter(h => h.stocktakeId === stocktakeId));
    },
  });
}

/** Number of NEW hints, for the menu badge (PRODUCT_READ; `undefined` while unknown). */
export function useNewMixupCount(enabled = true): number | undefined {
  const query = useMixupHintsQuery({ status: 'NEW' });
  return enabled ? query.data?.length : undefined;
}

type Decision = 'accept' | 'dismiss';

/** Accept / dismiss (MIXUP_DECIDE: supervisor, finance, admin). 409 `MIXUP_HINT_CLOSED` once the stocktake is posted. */
export function useDecideMixupMutation(decision: Decision) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<MixupHint> => {
      if (!fixturesEnabled()) {
        return http<MixupHint>(`${BASE}/mixup-hints/${encodeURIComponent(id)}/${decision}`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const hint = mixupFixtures.find(h => h.id === id);
        if (!hint) throw reject(404, 'MIXUP_HINT_NOT_FOUND', 'Hint not found');
        const status: MixupStatus = decision === 'accept' ? 'ACCEPTED' : 'DISMISSED';
        if (hint.status !== 'NEW' && hint.status !== status) {
          throw reject(409, 'MIXUP_HINT_CLOSED', 'The hint is already decided');
        }
        return mixupFixtures.update(
          h => h.id === id,
          h => ({ ...h, status, decidable: false, decidedBy: 'demo', decidedAt: new Date().toISOString() })
        )!;
      });
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.mixups(tenant) }),
  });
}
