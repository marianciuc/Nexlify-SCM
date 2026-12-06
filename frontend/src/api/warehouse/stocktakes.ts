import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { StatusCode } from '@/components/status/status-meta';

import { batchFixtures } from './batches';
import { stockFixtures } from './fixtures';
import { zoneFixtures } from './locations';

// ================================================================ SCR-311 / SCR-312 / DLG-308 / DLG-309 (PF-11)
// TODO(api): stocktake endpoints (30-Services 34, INW) do not exist yet; fixture mode serves the Figma demo data.

/** Stocktake machine (81 §3 `stocktake`). */
export type StocktakeStatus = StatusCode<'stocktake'>;

export interface StocktakeLine {
  id: string;
  location: string;
  batchNo: string;
  productName: string;
  /** System quantity (hidden from the counter in blind mode). */
  expected: number;
  /** `null` = not counted yet (or sent back for a recount). */
  counted: number | null;
  /** Counted a second time — a difference above the tolerance is then confirmed. */
  recounted?: boolean;
  /** Decimal string in PLN (💰) used to value differences. */
  unitCost: string;
  /** Order whose reservation sits on this batch — a shortage here blocks posting (409). */
  reservedOrderNo?: string;
  /** The product (`StocktakeLineView.productId`); absent in fixtures. */
  productId?: string;
  /** A line added during counting for a product that was not on the sheet (it has no system quantity: `expected` 0). */
  added?: boolean;
  /** User id of who added the line, and when (ISO instant). */
  addedBy?: string;
  addedAt?: string;
}

export interface Stocktake {
  /** Route param of SCR-312 = stocktake number (`INW/SZC1/2026/11/0004`). */
  id: string;
  number: string;
  warehouseCode: string;
  /** `null` = whole warehouse. */
  zoneId: string | null;
  startedAt: string;
  /** All positions in scope (the sheet lists the ones that need attention first). */
  positions: number;
  counterName: string;
  blind: boolean;
  status: StocktakeStatus;
  lines: StocktakeLine[];
  /** Posted stocktakes: totals of the INW document (lines are archived with it). */
  posted?: { differences: number; value: string };
}

export type StocktakeLineState = 'PENDING' | 'MATCH' | 'TOLERANCE' | 'RECOUNT' | 'RESERVED' | 'CONFIRMED';

/** Auto-accepted difference: max(1 szt.; 0,5 %) of the system quantity (82 SCR-312). */
export const stocktakeTolerance = (expected: number) => Math.max(1, expected * 0.005);

export function stocktakeLineState(line: StocktakeLine): StocktakeLineState {
  if (line.counted === null) return 'PENDING';
  // a line added while counting is the finding itself (nothing to compare with): no recount is asked for
  if (line.added) return line.counted === 0 ? 'MATCH' : 'CONFIRMED';
  const diff = line.counted - line.expected;
  if (diff === 0) return 'MATCH';
  if (Math.abs(diff) <= stocktakeTolerance(line.expected)) return 'TOLERANCE';
  if (diff < 0 && line.reservedOrderNo) return 'RESERVED';
  return line.recounted ? 'CONFIRMED' : 'RECOUNT';
}

const money = (value: number) => (Math.round(value * 100) / 100).toFixed(2);

/** Shortage / surplus totals of the counted lines (DLG-309, list column „Różnice”). */
export function stocktakeTotals(stocktake: Stocktake) {
  let shortageQty = 0;
  let shortageValue = 0;
  let surplusQty = 0;
  let surplusValue = 0;
  let differences = 0;
  for (const line of stocktake.lines) {
    if (line.counted === null) continue;
    const diff = line.counted - line.expected;
    if (diff === 0) continue;
    differences += 1;
    if (diff < 0) {
      shortageQty -= diff;
      shortageValue += diff * Number(line.unitCost);
    } else {
      surplusQty += diff;
      surplusValue += diff * Number(line.unitCost);
    }
  }
  if (stocktake.posted && stocktake.lines.length === 0) {
    return {
      differences: stocktake.posted.differences,
      shortageQty,
      surplusQty,
      shortageValue: stocktake.posted.value,
      surplusValue: '0.00',
      result: stocktake.posted.value,
    };
  }
  return {
    differences,
    shortageQty,
    surplusQty,
    shortageValue: money(shortageValue),
    surplusValue: money(surplusValue),
    result: money(shortageValue + surplusValue),
  };
}

/** Warsaw wall time: CEST (+02:00) until the last Sunday of October 2026 (25.10), CET after. */
const at = (date: string, time: string) => `${date}T${time}:00${date < '2026-10-25' ? '+02:00' : '+01:00'}`;

const INITIAL: Stocktake[] = [
  {
    id: 'INW/SZC1/2026/11/0004',
    number: 'INW/SZC1/2026/11/0004',
    warehouseCode: 'SZC1',
    zoneId: 'SZC1-A',
    startedAt: at('2026-11-22', '07:00'),
    positions: 48,
    counterName: 'Piotr Zieliński',
    blind: true,
    status: 'COUNTED',
    lines: [
      {
        id: 'l1',
        location: 'A-01-02',
        batchNo: 'F-2611-07',
        productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
        expected: 412,
        counted: 408,
        unitCost: '45.50',
      },
      {
        id: 'l2',
        location: 'A-02-01',
        batchNo: 'C-2610-22',
        productName: 'Środek czyszczący ChemPol Pro 5 l',
        expected: 186,
        counted: 184,
        unitCost: '29.45',
        reservedOrderNo: 'ZAM/2026/11/0143',
      },
      {
        id: 'l3',
        location: 'A-02-03',
        batchNo: 'C-2611-03',
        productName: 'Środek czyszczący ChemPol Pro 5 l',
        expected: 240,
        counted: 240,
        unitCost: '29.40',
      },
      {
        id: 'l4',
        location: 'A-03-01',
        batchNo: 'T-2609-14',
        productName: 'Taśma pakowa 48 mm × 66 m, brązowa',
        expected: 1080,
        counted: 1081,
        unitCost: '2.50',
      },
    ],
  },
  {
    id: 'INW/SZC1/2026/10/0003',
    number: 'INW/SZC1/2026/10/0003',
    warehouseCode: 'SZC1',
    zoneId: null,
    startedAt: at('2026-10-31', '06:00'),
    positions: 412,
    counterName: 'Piotr Zieliński',
    blind: true,
    status: 'POSTED',
    lines: [],
    posted: { differences: 11, value: '-86.10' },
  },
  {
    id: 'INW/WAW1/2026/10/0002',
    number: 'INW/WAW1/2026/10/0002',
    warehouseCode: 'WAW1',
    zoneId: 'WAW1-B',
    startedAt: at('2026-10-24', '15:00'),
    positions: 96,
    counterName: 'Ewa Lis',
    blind: false,
    status: 'POSTED',
    lines: [],
    posted: { differences: 0, value: '0.00' },
  },
];

export const stocktakeFixtures = createFixtureCollection<Stocktake>(() => INITIAL);

const reject = (status: number, code: string, detail: string, fields: Record<string, string | number> = {}) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, message: String(message) })),
  });

function patch(id: string, allowed: StocktakeStatus[], change: (s: Stocktake) => Stocktake): Stocktake {
  const current = stocktakeFixtures.find(s => s.id === id);
  if (!current) throw reject(404, 'NOT_FOUND', 'Stocktake not found');
  if (!allowed.includes(current.status)) {
    throw reject(409, 'STOCKTAKE_INVALID_TRANSITION', `Stocktake is ${current.status}`);
  }
  return stocktakeFixtures.update(s => s.id === id, change)!;
}

export function useStocktakesQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.stocktakes(tenant), fixtureScenario()],
    queryFn: async (): Promise<Stocktake[]> => {
      if (!fixturesEnabled()) return http<Stocktake[]>('/api/v1/inventory/stocktakes'); // TODO(api)
      return fixtureResponse(() => (fixtureScenario() === 'empty' ? [] : stocktakeFixtures.all()));
    },
  });
}

/** One stocktake with its sheet; `null` when the number is unknown (not-found frame). */
export function useStocktakeQuery(id: string) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.stocktakes(tenant), 'detail', id],
    queryFn: async (): Promise<Stocktake | null> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(`/api/v1/inventory/stocktakes/${encodeURIComponent(id)}`); // TODO(api)
      }
      return fixtureResponse(() => stocktakeFixtures.find(s => s.id === id) ?? null);
    },
  });
}

function useStocktakeInvalidation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stocktakes(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.batches(tenant) }),
      // the hints follow the counts (the server rebuilds the undecided ones) and posting closes them
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.mixups(tenant) }),
    ]);
}

export interface StartStocktakeInput {
  warehouseCode: string;
  /** `null` = whole warehouse. */
  zoneId: string | null;
  blind: boolean;
  counterName: string;
}

/** DLG-308: opens the sheet (COUNTING) with the batches stored in the scope. */
export function useStartStocktakeMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async (input: StartStocktakeInput): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>('/api/v1/inventory/stocktakes', { method: 'POST', body: input }); // TODO(api)
      }
      return fixtureResponse(() => {
        const zone = zoneFixtures.find(z => z.id === input.zoneId) ?? null;
        const now = new Date();
        const [year, month] = now.toISOString().slice(0, 7).split('-');
        const seq =
          stocktakeFixtures.all().reduce((max, s) => Math.max(max, Number(s.number.split('/').pop())), 0) + 1;
        const number = `INW/${input.warehouseCode}/${year}/${month}/${String(seq).padStart(4, '0')}`;
        const lines = batchFixtures
          .all()
          .filter(
            b =>
              b.warehouseCode === input.warehouseCode &&
              b.onHand > 0 &&
              (!zone || b.location.startsWith(`${zone.code}-`))
          )
          .map<StocktakeLine>((b, i) => ({
            id: `l${i + 1}`,
            location: b.location,
            batchNo: b.batchNo,
            productName: b.productName,
            expected: b.onHand,
            counted: null,
            unitCost: b.unitCost,
          }));
        return stocktakeFixtures.upsert(
          {
            id: number,
            number,
            warehouseCode: input.warehouseCode,
            zoneId: input.zoneId,
            startedAt: now.toISOString(),
            positions: lines.length,
            counterName: input.counterName,
            blind: input.blind,
            status: 'COUNTING',
            lines,
          },
          s => s.id
        );
      });
    },
    onSuccess: invalidate,
  });
}

export interface SaveCountsInput {
  id: string;
  /** Line id → counted quantity. */
  counts: Record<string, number>;
}

/** SCR-312.01 Zapisz liczenie: stores the counts; the sheet becomes COUNTED once every line has one. */
export function useSaveStocktakeCountsMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async ({ id, counts }: SaveCountsInput): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(`/api/v1/inventory/stocktakes/${encodeURIComponent(id)}/counts`, {
          method: 'PUT',
          body: { counts },
        }); // TODO(api)
      }
      return fixtureResponse(() =>
        patch(id, ['OPEN', 'COUNTING'], s => {
          const lines = s.lines.map(l => (l.id in counts ? { ...l, counted: counts[l.id]! } : l));
          return { ...s, lines, status: lines.every(l => l.counted !== null) ? 'COUNTED' : 'COUNTING' };
        })
      );
    },
    onSuccess: invalidate,
  });
}

/** SCR-312.02 Przelicz ponownie: lines above the tolerance (or one line) go back to COUNTING. */
export function useRecountStocktakeMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async ({ id, lineId }: { id: string; lineId?: string }): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(`/api/v1/inventory/stocktakes/${encodeURIComponent(id)}/recount`, {
          method: 'POST',
          body: { lineId },
        }); // TODO(api)
      }
      return fixtureResponse(() =>
        patch(id, ['COUNTING', 'COUNTED'], s => {
          const lines = s.lines.map(l => {
            const state = stocktakeLineState(l);
            const hit = lineId ? l.id === lineId : state === 'RECOUNT' || state === 'RESERVED' || state === 'CONFIRMED';
            return hit ? { ...l, counted: null, recounted: true } : l;
          });
          return { ...s, lines, status: lines.some(l => l.counted === null) ? 'COUNTING' : s.status };
        })
      );
    },
    onSuccess: invalidate,
  });
}

/** Row action on a „Rezerwacja” line: the reservation is moved to another batch, unblocking the shortage. */
export function useMoveStocktakeReservationMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async ({ id, lineId }: { id: string; lineId: string }): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(
          `/api/v1/inventory/stocktakes/${encodeURIComponent(id)}/lines/${encodeURIComponent(lineId)}/move-reservation`,
          { method: 'POST' }
        ); // TODO(api)
      }
      return fixtureResponse(() =>
        patch(id, ['COUNTING', 'COUNTED'], s => ({
          ...s,
          lines: s.lines.map(l => (l.id === lineId ? { ...l, reservedOrderNo: undefined, recounted: true } : l)),
        }))
      );
    },
    onSuccess: invalidate,
  });
}

export interface AddStocktakeLineInput {
  /** Stocktake id (or number). */
  id: string;
  productId: string;
  locationId: string;
  /** At least 1. */
  counted: number;
}

/**
 * `POST /stocktakes/{id}/lines` (STOCK_DOC_WRITE): a counted product that is not on the sheet. Only while the
 * stocktake is COUNTING. 422 `STOCKTAKE_INVALID` when the sheet already has the product at that location (or it is
 * outside the zone), 404 `PRODUCT_NOT_FOUND` / `LOCATION_NOT_FOUND`, 409 `STOCKTAKE_INVALID_TRANSITION` once closed.
 */
export function useAddStocktakeLineMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async ({ id, ...body }: AddStocktakeLineInput): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(`/api/v1/inventory/stocktakes/${encodeURIComponent(id)}/lines`, {
          method: 'POST',
          body,
        });
      }
      return fixtureResponse(() =>
        patch(id, ['COUNTING'], s => {
          if (s.lines.some(l => l.productId === body.productId && l.location === body.locationId)) {
            throw reject(422, 'STOCKTAKE_INVALID', 'The product is already counted in this location', {
              productId: 'already on the sheet',
            });
          }
          const line: StocktakeLine = {
            id: `l${s.lines.length + 1}`,
            location: body.locationId,
            batchNo: `INW ${s.number}-${s.lines.length + 1}`,
            productName: body.productId,
            expected: 0,
            counted: body.counted,
            unitCost: '0.00',
            productId: body.productId,
            added: true,
            addedBy: 'demo',
            addedAt: new Date().toISOString(),
          };
          return { ...s, lines: [...s.lines, line], positions: s.positions + 1 };
        })
      );
    },
    onSuccess: invalidate,
  });
}

/**
 * DLG-309 Zatwierdź i zaksięguj: 409 STOCKTAKE_SHORTAGE_RESERVED while a shortage sits on reserved goods;
 * otherwise the INW document is created and batch / stock quantities are corrected.
 */
export function usePostStocktakeMutation() {
  const invalidate = useStocktakeInvalidation();
  return useMutation({
    mutationFn: async ({ id }: { id: string }): Promise<Stocktake> => {
      if (!fixturesEnabled()) {
        return http<Stocktake>(`/api/v1/inventory/stocktakes/${encodeURIComponent(id)}/post`, { method: 'POST' }); // TODO(api)
      }
      return fixtureResponse(() => {
        const current = stocktakeFixtures.find(s => s.id === id);
        const blocked = current?.lines.find(l => stocktakeLineState(l) === 'RESERVED');
        if (blocked) {
          throw reject(409, 'STOCKTAKE_SHORTAGE_RESERVED', 'Shortage on reserved stock', {
            qty: blocked.expected - (blocked.counted ?? 0),
            batch: blocked.batchNo,
            order: blocked.reservedOrderNo ?? '',
          });
        }
        const posted = patch(id, ['COUNTED'], s => {
          const totals = stocktakeTotals(s);
          return { ...s, status: 'POSTED', posted: { differences: totals.differences, value: totals.result } };
        });
        for (const line of posted.lines) {
          const diff = (line.counted ?? line.expected) - line.expected;
          if (diff === 0) continue;
          const batch = batchFixtures.update(
            b => b.batchNo === line.batchNo && b.warehouseCode === posted.warehouseCode,
            b => ({ ...b, onHand: Math.max(0, b.onHand + diff) })
          );
          if (!batch) continue;
          stockFixtures.update(
            s => s.warehouseCode === posted.warehouseCode && s.batches.some(b => b.batchNo === line.batchNo),
            s => ({
              ...s,
              onHand: Math.max(0, s.onHand + diff),
              batches: s.batches.map(b =>
                b.batchNo === line.batchNo ? { ...b, onHand: Math.max(0, b.onHand + diff) } : b
              ),
            })
          );
        }
        return posted;
      });
    },
    onSuccess: invalidate,
  });
}
