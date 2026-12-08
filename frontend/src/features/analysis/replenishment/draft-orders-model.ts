import type { ReplenishmentItem } from '@/api/analytics/forecast-types';
import type { PurchaseOrderInput } from '@/api/trade/types';

/** One draft purchase order: a supplier and a warehouse (plan decision 1: one create call per such group). */
export interface DraftGroup {
  supplierId: string;
  supplierName: string;
  warehouseId: string;
  lines: { productId: string; quantity: number }[];
  /** today + ⌈the longest lead time of the group⌉ days; `null` when no line has a lead time (never defaulted). */
  expectedDate: string | null;
}

export interface DraftPlan {
  groups: DraftGroup[];
  /** Have a quantity to order but no supplier: "wybierz dostawcę". */
  withoutSupplier: ReplenishmentItem[];
  /** Have a supplier but no warehouse: the dialog asks for one. */
  withoutWarehouse: ReplenishmentItem[];
}

const DAY_MS = 86_400_000;

/** `2026-12-08` + 10 → `2026-12-18` (calendar arithmetic on the date itself, no time zone involved). */
export function addDays(day: string, days: number): string {
  const [y, m, d] = day.split('-').map(Number) as [number, number, number];
  return new Date(Date.UTC(y, m - 1, d) + days * DAY_MS).toISOString().slice(0, 10);
}

/** Items to order now: only `suggestedQty > 0`, grouped by supplier × warehouse in first-seen order. */
export function groupDrafts(items: ReplenishmentItem[], today: string): DraftPlan {
  const groups = new Map<string, DraftGroup & { lead: number | null }>();
  const withoutSupplier: ReplenishmentItem[] = [];
  const withoutWarehouse: ReplenishmentItem[] = [];
  for (const item of items) {
    const quantity = item.suggestedQty ?? 0;
    if (!(quantity > 0)) continue;
    if (!item.supplier) {
      withoutSupplier.push(item);
      continue;
    }
    if (!item.warehouseId) {
      withoutWarehouse.push(item);
      continue;
    }
    const key = `${item.supplier.id}|${item.warehouseId}`;
    let group = groups.get(key);
    if (!group) {
      group = { supplierId: item.supplier.id, supplierName: item.supplier.name, warehouseId: item.warehouseId, lines: [], expectedDate: null, lead: null };
      groups.set(key, group);
    }
    group.lines.push({ productId: item.productId, quantity });
    if (item.leadTimeDays !== null && Number.isFinite(item.leadTimeDays)) group.lead = Math.max(group.lead ?? 0, Math.ceil(item.leadTimeDays));
  }
  return {
    groups: [...groups.values()].map(({ lead, ...group }) => ({ ...group, expectedDate: lead === null ? null : addDays(today, lead) })),
    withoutSupplier,
    withoutWarehouse,
  };
}

/** The same items with the warehouse the user picked for those that had none. */
export const withWarehouse = (items: ReplenishmentItem[], warehouseId: string): ReplenishmentItem[] => items.map((i) => ({ ...i, warehouseId }));

/** `2026-12-08` or an instant → `08.12.2026` (Warsaw date), always Polish: the note is stored data, not UI copy. */
export function noteDate(value: string): string {
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) return `${value.slice(8, 10)}.${value.slice(5, 7)}.${value.slice(0, 4)}`;
  return new Intl.DateTimeFormat('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'Europe/Warsaw' }).format(new Date(value));
}

export const DRAFT_NOTE_PREFIX = 'Utworzone z rekomendacji prognozy z ';

/**
 * The body of `POST /api/v1/inventory/purchase-orders`: `netPrice` is omitted on purpose (the server takes the last
 * purchase price of the supplier), the note names the run the recommendation comes from.
 */
export function toPurchaseOrderInput(group: DraftGroup, today: string, runDate: string, units: Record<string, string> = {}): PurchaseOrderInput {
  return {
    counterpartyId: group.supplierId,
    warehouseId: group.warehouseId,
    orderDate: today,
    expectedDate: group.expectedDate,
    note: `${DRAFT_NOTE_PREFIX}${noteDate(runDate)}`,
    lines: group.lines.map((l) => ({ productId: l.productId, unit: units[l.productId] ?? 'szt.', quantity: l.quantity })),
  };
}
