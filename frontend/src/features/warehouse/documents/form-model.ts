import type { StockDocFormType, StockDocInput, StockDocLineInput } from '@/api/warehouse/documents';
import { EMPTY_VALUE } from '@/lib/format';

/** `12,40` / `12.40` / `+180,00 zł` → number; `null` when it is not a number. */
export function parseDecimal(text: string): number | null {
  const cleaned = text.replace(/\s|zł/g, '').replace(',', '.');
  if (!cleaned || !/^[+-]?\d+(\.\d+)?$/.test(cleaned)) return null;
  return Number(cleaned);
}

export const todayIso = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Warsaw' }).format(new Date());

/** Figma „Partia · ważność”: expiry as `03.2028`, `—` when the batch does not expire. */
export const expiryLabel = (expiresAt: string | null) =>
  expiresAt ? `${expiresAt.slice(5, 7)}.${expiresAt.slice(0, 4)}` : EMPTY_VALUE;

export function emptyInput(type: StockDocFormType): StockDocInput {
  return {
    type,
    warehouseCode: 'SZC1',
    targetWarehouseCode: type === 'MM' ? 'WAW1' : undefined,
    transport: type === 'MM' ? 'PLATFORM_TRIP' : undefined,
    date: todayIso(),
    lines: [],
    costs: [],
    correction: type === 'PZK' ? { costKind: 'TRANSPORT', amount: '', key: 'weight' } : undefined,
  };
}

/** Fixture scenarios that preload the Figma demo draft into the entry forms. */
export const DEMO_SCENARIOS = ['demo', 'invalid', 'periodClosed', 'alreadyPosted', 'batchConsumed'];

/** A fresh line id for a batch split off another line. */
const newLineId = () => `l-${crypto.randomUUID()}`;

/**
 * The line to add when "Dodaj partię" splits a batch off `source`: same product, unit and — the point — the SAME
 * `orderLineId` (saving sends it, so the server matches the new batch to the order line and an operator, who cannot
 * type a price, is not asked for one). A new id; no batch, quantity, expiry or computed money yet.
 */
export function splitOff(source: StockDocLineInput): StockDocLineInput {
  // computed by the server for the source line: the new batch has none of them
  const rest: Record<string, unknown> = { ...source };
  for (const key of ['allocated', 'unitCost', 'value', 'linkedLineId', 'reason']) delete rest[key];
  return {
    ...(rest as unknown as StockDocLineInput),
    id: newLineId(),
    batchNo: '',
    expiresAt: null,
    quantity: 0,
    enteredQuantity: source.enteredUnit ? 0 : source.enteredQuantity,
    orderLineId: source.orderLineId,
  };
}
