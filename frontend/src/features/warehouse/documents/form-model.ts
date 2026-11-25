import type { StockDocFormType, StockDocInput } from '@/api/warehouse/documents';
import { EMPTY_VALUE } from '@/lib/format';

/** `12,40` / `12.40` / `+180,00 zł` → number; `null` when it is not a number. */
export function parseDecimal(text: string): number | null {
  const cleaned = text.replace(/\s|zł/g, '').replace(',', '.');
  if (!cleaned || !/^[+-]?\d+(\.\d+)?$/.test(cleaned)) return null;
  return Number(cleaned);
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Local calendar date of a picker value → `2026-11-12`. */
export const toIsoDate = (date: Date) =>
  `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;

/** ISO date → picker value at local noon (no day shift across time zones). */
export const fromIsoDate = (iso: string | undefined) => (iso ? new Date(`${iso}T12:00:00`) : undefined);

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
