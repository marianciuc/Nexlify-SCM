import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { emitFixtureEvent } from '@/api/fixture-bridge';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import {
  fulfillmentFixtures,
  loadingDayFixtures,
  stockFixtures,
  WAREHOUSE_SELLER_NAME,
} from './fixtures';
import type {
  DockBooking,
  FulfillmentOrder,
  HandlingUnit,
  LoadingDay,
  PickLine,
  StockLevel,
  StockLevelChange,
} from './types';

// ================================================================ Magazyn screens (PF-01, PF-05, PF-06)
// TODO(api): none of the endpoints below exist in the backend yet; fixtures mode serves the Figma demo data.

const reject = (
  status: number,
  code: string,
  detail: string,
  fields: Record<string, string | number> = {}
) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, message: String(message) })),
  });

/** `{stop: '3'}` from an ApiError's field list (interpolation values for `warehouse.errors.*`). */
export function apiErrorParams(error: unknown): Record<string, string> {
  if (!(error instanceof ApiError)) return {};
  return Object.fromEntries(error.errors.filter(e => e.field).map(e => [e.field!, e.message]));
}

// ---------------------------------------------------------------- SCR-302 / DLG-302

export function useStockLevelsQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: queryKeys.warehouse.stock(tenant),
    queryFn: async (): Promise<StockLevel[]> => {
      if (fixturesEnabled()) return fixtureResponse(() => stockFixtures.all());
      return http<StockLevel[]>('/api/v1/inventory/stock-levels'); // TODO(api)
    },
  });
}

/** History of reorder-point changes of a product (all its warehouses), newest first, at most `limit` (1…100). */
export function useStockLevelChanges(productId: string | undefined, limit = 50) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.stock(tenant), 'changes', productId, limit] as const,
    enabled: Boolean(productId) && !fixturesEnabled(),
    queryFn: () =>
      http<StockLevelChange[]>(
        `/api/v1/inventory/products/${encodeURIComponent(productId!)}/stock-level-changes?limit=${limit}`
      ),
  });
}

export interface StockLevelBoundsInput {
  id: string;
  /** Minimum = reorder point. */
  min: number;
  max: number | null;
  reorderQty: number | null;
  /**
   * Roles to notify. Given only when they changed: `PUT .../reorder-point` (WAREHOUSE_WRITE) owns them and is called
   * first, so the bounds call (PRODUCT_WRITE, runs the low-stock check) already sees the final settings.
   */
  notify?: StockLevel['notify'];
  /** The reorder point as loaded; the notify endpoint takes one, the bounds call right after sets the new minimum. */
  currentReorderPoint?: number;
  /**
   * A product that has no stock row in the warehouse yet: `id` is not a stock-level id then, and the levels are saved
   * by product and warehouse (`PUT /warehouses/{warehouseId}/stock-levels/{productId}`, PRODUCT_WRITE), which creates
   * the row. The notify roles are not part of that call.
   */
  target?: { warehouseId: string; warehouseCode: string; productId: string; productName: string };
  /** Where the change comes from; absent = `MANUAL`. `FORECAST` (with the run) marks a reorder point set from the forecast. */
  source?: 'MANUAL' | 'FORECAST';
  forecastRunId?: string;
}

/** Set on the error of a save that stopped half way: the notify settings had already been saved. */
export const isNotifySavedError = (error: unknown): boolean =>
  typeof error === 'object' &&
  error !== null &&
  (error as { notifySaved?: unknown }).notifySaved === true;

/** DLG-302: min / max / reorder quantity of a stock level (server rule: max >= min) and, optionally, who is notified. */
export function useSaveStockLevelMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({
      id,
      min,
      max,
      reorderQty,
      notify,
      currentReorderPoint,
      target,
      source,
      forecastRunId,
    }: StockLevelBoundsInput) => {
      const origin = { ...(source ? { source } : {}), ...(forecastRunId ? { forecastRunId } : {}) };
      if (target) {
        if (!fixturesEnabled()) {
          await http(
            `/api/v1/inventory/warehouses/${encodeURIComponent(target.warehouseId)}/stock-levels/${encodeURIComponent(target.productId)}`,
            { method: 'PUT', body: { min, max, reorderQty, ...origin } }
          );
          return;
        }
        await fixtureResponse(() => {
          if (max !== null && max < min) {
            throw reject(422, 'REORDER_POINT_INVALID', 'min, max and reorderQty are invalid', { max: 'MAX' });
          }
          const row = stockFixtures.find(
            s => s.productName === target.productName && s.warehouseCode === target.warehouseCode
          );
          if (row) {
            stockFixtures.update(
              s => s.id === row.id,
              s => ({ ...s, reorderPoint: min, max, reorderQty })
            );
          } else {
            stockFixtures.upsert(
              {
                id: `lvl-${target.productId}-${target.warehouseCode}`,
                productName: target.productName,
                gtin: '',
                warehouseCode: target.warehouseCode,
                onHand: 0,
                reserved: 0,
                blocked: 0,
                inTransit: null,
                reorderPoint: min,
                max,
                reorderQty,
                notify: ['WSV', 'OWN'],
                value: '0.00',
                batches: [],
              },
              s => s.id
            );
          }
        });
        return;
      }
      const url = `/api/v1/inventory/stock-levels/${encodeURIComponent(id)}`;
      let notifySaved = false;
      try {
        if (!fixturesEnabled()) {
          if (notify) {
            await http(`${url}/reorder-point`, {
              method: 'PUT',
              body: { reorderPoint: currentReorderPoint ?? min, notify },
            });
            notifySaved = true;
          }
          await http(url, { method: 'PUT', body: { min, max, reorderQty, ...origin } });
          return;
        }
        if (notify) {
          await fixtureResponse(() =>
            stockFixtures.update(
              s => s.id === id,
              s => ({ ...s, notify })
            )
          );
          notifySaved = true;
        }
        await fixtureResponse(() => {
          if (max !== null && max < min) {
            throw reject(422, 'REORDER_POINT_INVALID', 'min, max and reorderQty are invalid', {
              max: 'MAX',
            });
          }
          stockFixtures.update(
            s => s.id === id,
            s => ({ ...s, reorderPoint: min, max, reorderQty })
          );
        });
      } catch (error) {
        // The first call is already saved: the caller must be able to tell the user what went through.
        if (notifySaved && typeof error === 'object' && error !== null)
          Object.assign(error, { notifySaved: true });
        throw error;
      }
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
  });
}

// ---------------------------------------------------------------- SCR-316 / SCR-317 / DLG-313 / DLG-314

export function useFulfillmentOrdersQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: queryKeys.warehouse.fulfillment(tenant),
    queryFn: async (): Promise<FulfillmentOrder[]> => {
      if (fixturesEnabled()) return fixtureResponse(() => fulfillmentFixtures.all());
      return http<FulfillmentOrder[]>('/api/v1/fulfillment/orders'); // TODO(api)
    },
  });
}

function updateOrder(
  id: string,
  patch: (order: FulfillmentOrder) => FulfillmentOrder
): FulfillmentOrder {
  const updated = fulfillmentFixtures.update(o => o.id === id, patch);
  if (!updated) throw reject(404, 'NOT_FOUND', 'Order not found');
  return updated;
}

function withLine(
  order: FulfillmentOrder,
  lineId: string,
  patch: (line: PickLine) => PickLine
): FulfillmentOrder {
  return { ...order, lines: order.lines.map(l => (l.id === lineId ? patch(l) : l)) };
}

function useFulfillmentMutation<TInput>(
  path: (input: TInput) => { url: string; body?: unknown },
  fixture: (input: TInput) => FulfillmentOrder
) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: TInput) => {
      if (!fixturesEnabled()) {
        const { url, body } = path(input);
        return http<FulfillmentOrder>(url, { method: 'POST', body }); // TODO(api)
      }
      return fixtureResponse(() => fixture(input));
    },
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.fulfillment(tenant) }),
  });
}

const orderUrl = (orderId: string, action: string) =>
  `/api/v1/fulfillment/orders/${encodeURIComponent(orderId)}/${action}`;

/** SCR-317.02: confirm a pick line (scan). `quantity` below the ordered amount = partial pick (S1). */
export function useConfirmPickMutation() {
  return useFulfillmentMutation(
    (input: { orderId: string; lineId: string; quantity: number }) => ({
      url: orderUrl(input.orderId, 'picks'),
      body: input,
    }),
    ({ orderId, lineId, quantity }) => {
      const before = fulfillmentFixtures.find(o => o.id === orderId);
      const updated = updateOrder(orderId, order => ({
        ...withLine(order, lineId, l => ({
          ...l,
          picked: quantity,
          status: quantity >= l.quantity ? 'PICKED' : quantity > 0 ? 'PARTIAL' : 'PENDING',
        })),
        status: order.status === 'PAID' ? 'IN_PROCESSING' : order.status,
      }));
      // Picking started: the buyer's order moves PAID → IN_PROCESSING (api/fixture-bridge).
      if (updated.purchaseOrder && before?.status === 'PAID')
        emitFixtureEvent({ type: 'fulfilment.started', orderNumber: updated.orderNumber });
      return updated;
    }
  );
}

/** DLG-313: manual batch change with the FEFO deviation reason. */
export function useChangeBatchMutation() {
  return useFulfillmentMutation(
    (input: { orderId: string; lineId: string; batchNo: string; reason: string }) => ({
      url: orderUrl(input.orderId, 'batch-change'),
      body: input,
    }),
    ({ orderId, lineId, batchNo, reason }) =>
      updateOrder(orderId, order =>
        withLine(order, lineId, l => {
          const option = l.batchOptions.find(b => b.batchNo === batchNo);
          if (!option || option.blockedReason)
            throw reject(422, 'BATCH_ALREADY_CONSUMED', 'Batch not available');
          const fefoBatch = [...l.batchOptions]
            .filter(b => !b.blockedReason)
            .sort((a, b) => a.expiresAt.localeCompare(b.expiresAt))[0];
          return {
            ...l,
            batchNo,
            batchExpiresAt: option.expiresAt,
            location: option.location,
            fefo: fefoBatch?.batchNo === batchNo,
            deviationReason: fefoBatch?.batchNo === batchNo ? undefined : reason,
          };
        })
      )
  );
}

let ssccSeq = 4210;

/** SCR-317.04: pack the picked, not yet packed lines into a new EUR pallet (SSCC). */
export function useCreateHandlingUnitMutation() {
  return useFulfillmentMutation(
    (input: { orderId: string }) => ({ url: orderUrl(input.orderId, 'handling-units') }),
    ({ orderId }) =>
      updateOrder(orderId, order => {
        const packed = new Set(order.units.flatMap(u => u.contents.split(' · ')));
        const candidates = order.lines.filter(
          l => l.picked > 0 && !packed.has(`${l.shortName} × ${l.picked}`)
        );
        if (candidates.length === 0)
          throw reject(422, 'NOTHING_TO_PACK', 'No picked lines left to pack');
        ssccSeq += 1;
        const unit: HandlingUnit = {
          sscc: `(00)05901234000000${String(ssccSeq).padStart(4, '0')}`,
          type: 'EUR_PALLET',
          contents: candidates.map(l => `${l.shortName} × ${l.picked}`).join(' · '),
          weightKg: Math.round(
            candidates.reduce((sum, l) => sum + l.picked * l.weightKgPerUnit, 0) + 25
          ),
        };
        return { ...order, units: [...order.units, unit] };
      })
  );
}

/** DLG-314: ShipmentReady → READY_FOR_PLANNING (D+1 planning). */
export function useMarkReadyMutation() {
  return useFulfillmentMutation(
    (input: { orderId: string }) => ({ url: orderUrl(input.orderId, 'ready') }),
    ({ orderId }) => {
      const updated = updateOrder(orderId, order => {
        if (order.lines.some(l => l.status === 'PENDING'))
          throw reject(409, 'ORDER_INVALID_TRANSITION', 'Lines left to pick', {
            status: order.status,
          });
        if (order.units.length === 0) throw reject(422, 'HU_REQUIRED', 'No handling units');
        return { ...order, status: 'READY_FOR_PLANNING' };
      });
      // ShipmentReady: the seller / buyer order advances and the shipment enters the planner pool.
      if (updated.purchaseOrder) {
        emitFixtureEvent({
          type: 'shipment.ready',
          orderNumber: updated.orderNumber,
          sender: WAREHOUSE_SELLER_NAME,
          senderCity: 'Szczecin',
          receiver: updated.buyerName,
          receiverCity: updated.deliveryCity ?? '',
          window: { start: updated.deliveryStart, end: updated.deliveryEnd },
          handlingUnits: updated.units.length,
          weightKg: updated.units.reduce((sum, u) => sum + u.weightKg, 0),
        });
      }
      return updated;
    }
  );
}

// ---------------------------------------------------------------- SCR-318 / SCR-319 / DLG-315 / DLG-316

export function useLoadingDayQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: queryKeys.warehouse.loading(tenant),
    queryFn: async (): Promise<LoadingDay> => {
      if (fixturesEnabled()) return fixtureResponse(() => loadingDayFixtures.all()[0]!);
      return http<LoadingDay>('/api/v1/dock-slots/today'); // TODO(api)
    },
  });
}

function updateBookings(patch: (booking: DockBooking, day: LoadingDay) => DockBooking): LoadingDay {
  const day = loadingDayFixtures.all()[0]!;
  const next = { ...day, bookings: day.bookings.map(b => patch(b, day)) };
  loadingDayFixtures.set([next]);
  return next;
}

function findBooking(id: string): DockBooking {
  const booking = loadingDayFixtures.all()[0]?.bookings.find(b => b.id === id);
  if (!booking) throw reject(404, 'NOT_FOUND', 'Dock slot not found');
  return booking;
}

function assertNotLocked(day: LoadingDay) {
  if (Date.now() > new Date(day.confirmBy).getTime()) {
    throw reject(409, 'DOCK_SLOT_LOCKED', 'The plan for tomorrow has been approved');
  }
}

function useLoadingMutation<TInput>(
  url: (input: TInput) => string,
  fixture: (input: TInput) => LoadingDay
) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: TInput) => {
      if (!fixturesEnabled()) return http<LoadingDay>(url(input), { method: 'POST', body: input }); // TODO(api)
      return fixtureResponse(() => fixture(input));
    },
    // Settled, not success: a rejected scan still records the foreign unit (HU_UNKNOWN row).
    onSettled: () =>
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.loading(tenant) }),
  });
}

const slotUrl = (slotId: string, action: string) =>
  `/api/v1/dock-slots/${encodeURIComponent(slotId)}/${action}`;

/** SCR-318.01: confirm PROPOSED slots before 18:00. */
export function useConfirmDockSlotsMutation() {
  return useLoadingMutation(
    () => '/api/v1/dock-slots/confirm',
    ({ ids }: { ids: string[] }) => {
      assertNotLocked(loadingDayFixtures.all()[0]!);
      return updateBookings(b =>
        ids.includes(b.id) && b.status === 'PROPOSED' ? { ...b, status: 'CONFIRMED' } : b
      );
    }
  );
}

/** DLG-315: ask the planner for another loading window. */
export function useRequestDockSlotChangeMutation() {
  return useLoadingMutation(
    (input: { slotId: string }) => slotUrl(input.slotId, 'change-request'),
    ({
      slotId,
      start,
      end,
      reason,
    }: {
      slotId: string;
      start: string;
      end: string;
      reason: string;
    }) => {
      const day = loadingDayFixtures.all()[0]!;
      const booking = findBooking(slotId);
      if (
        booking.status === 'IN_LOADING' ||
        booking.status === 'LOADED' ||
        booking.status === 'SHORT_LOADED'
      ) {
        throw reject(409, 'DOCK_SLOT_LOCKED', 'Slot already in progress');
      }
      // Requests stay possible after the 18:00 lock (X1 copy: "zmiany tylko przez prośbę o inną godzinę").
      const ms = (iso: string) => new Date(iso).getTime();
      const dayStart = ms(warsawFixtureAt(day, 6));
      const dayEnd = ms(warsawFixtureAt(day, 18));
      const busy = day.bookings.filter(
        b => b.id !== slotId && b.dockId === booking.dockId && b.status !== 'CANCELLED'
      );
      const overlaps = (from: number, to: number) =>
        busy.some(b => ms(b.start) < to && ms(b.end) > from);
      // The trip leaves the depot at 06:00 and is back by 18:00; the dock must be free in the window.
      if (
        ms(start) < dayStart ||
        ms(end) > dayEnd ||
        ms(end) <= ms(start) ||
        overlaps(ms(start), ms(end))
      ) {
        const length = Math.max(ms(end) - ms(start), 30 * 60_000);
        let proposal = dayStart;
        while (proposal + length <= dayEnd && overlaps(proposal, proposal + length))
          proposal += 30 * 60_000;
        const fmt = (time: number) =>
          new Intl.DateTimeFormat('pl-PL', {
            timeZone: 'Europe/Warsaw',
            hour: '2-digit',
            minute: '2-digit',
          }).format(new Date(time));
        throw reject(422, 'DOCK_SLOT_INFEASIBLE', 'Window not feasible for the trip', {
          window: `${fmt(proposal)}–${fmt(proposal + length)}`,
        });
      }
      return updateBookings(b =>
        b.id === slotId ? { ...b, requestedWindow: { start, end, reason } } : b
      );
    }
  );
}

/** `hour:00` on the loading day (fixtures only). */
function warsawFixtureAt(day: LoadingDay, hour: number): string {
  const base = new Date(day.confirmBy).getTime(); // 18:00 of the loading day
  return new Date(base + (hour - 18) * 3600_000).toISOString();
}

/** SCR-319.02: CONFIRMED → IN_LOADING. */
export function useStartLoadingMutation() {
  return useLoadingMutation(
    (input: { slotId: string }) => slotUrl(input.slotId, 'start'),
    ({ slotId }: { slotId: string }) =>
      updateBookings(b =>
        b.id === slotId && b.status === 'CONFIRMED' ? { ...b, status: 'IN_LOADING' } : b
      )
  );
}

const normalizeSscc = (code: string) => code.replace(/\D/g, '').replace(/^00(?=\d{18}$)/, '');

/** SCR-319.01 / DLG-207: scan one HU. Unknown codes → 422 HU_UNKNOWN, LIFO violations → 422 HU_WRONG_STOP. */
export function useScanHuMutation() {
  return useLoadingMutation(
    (input: { slotId: string }) => slotUrl(input.slotId, 'scans'),
    ({ slotId, code }: { slotId: string; code: string }) => {
      const booking = findBooking(slotId);
      const units = booking.units ?? [];
      const target = units.find(u => normalizeSscc(u.sscc) === normalizeSscc(code));
      if (!target) {
        updateBookings(b =>
          b.id === slotId
            ? {
                ...b,
                foreignScans: [
                  ...(b.foreignScans ?? []).filter(f => f.sscc !== code),
                  { sscc: code, code: 'HU_UNKNOWN' },
                ],
              }
            : b
        );
        throw reject(422, 'HU_UNKNOWN', 'Unknown handling unit', {
          code,
          trip: booking.tripNo ?? '',
        });
      }
      const blocking = units
        .filter(u => !u.scanned && u.stop > target.stop)
        .sort((a, b) => b.stop - a.stop)[0];
      if (!target.scanned && blocking) {
        throw reject(422, 'HU_WRONG_STOP', 'Load later stops first', {
          code,
          stop: target.stop,
          next: blocking.stop,
        });
      }
      return updateBookings(b =>
        b.id === slotId
          ? {
              ...b,
              status: b.status === 'CONFIRMED' ? 'IN_LOADING' : b.status,
              units: (b.units ?? []).map(u =>
                u.sscc === target.sscc ? { ...u, scanned: true } : u
              ),
            }
          : b
      );
    }
  );
}

export interface CompleteLoadingInput {
  slotId: string;
  sealNo: string;
  driverName: string;
  storekeeperName: string;
  /** Required when not every unit was scanned (SHORT_LOADED). */
  shortReason?: string;
}

/** DLG-316: signatures → LOADED / SHORT_LOADED, WZ posted, CMR signed. */
export function useCompleteLoadingMutation() {
  return useLoadingMutation(
    (input: CompleteLoadingInput) => slotUrl(input.slotId, 'complete'),
    ({ slotId, sealNo, shortReason }: CompleteLoadingInput) => {
      const booking = findBooking(slotId);
      if (booking.vehicle && booking.vehicle.type !== 'VAN' && !sealNo.trim()) {
        throw reject(422, 'SEAL_REQUIRED', 'Seal number required');
      }
      const short = (booking.units ?? []).some(u => !u.scanned);
      return updateBookings(b =>
        b.id === slotId
          ? {
              ...b,
              status: short ? 'SHORT_LOADED' : 'LOADED',
              sealNo: sealNo.trim() || undefined,
              shortReason: short ? shortReason : undefined,
              documents: (b.documents ?? []).map(d => ({ ...d, status: 'SIGNED' as const })),
            }
          : b
      );
    }
  );
}
