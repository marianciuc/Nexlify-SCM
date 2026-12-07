import type { CounterpartyPriceInput, CounterpartyPriceView, PriceItemInput, PriceItemView } from '@/api/trade';

import { parseDecimal } from '../../warehouse/documents/form-model';
import { priceText } from '../price-text';

/** One tier as typed: strings, because the fields are text until the form is saved. */
export interface TierRow {
  key: string;
  productId: string;
  sku: string;
  name: string;
  /** Whole base units the tier starts at. */
  minQty: string;
  /** Net price per base unit, PLN, up to 4 decimals. */
  netPrice: string;
  /** ISO dates; `''` = open. Only individual counterparty prices carry a period per tier. */
  validFrom: string;
  validTo: string;
  /** Base unit label of the product (`szt.`, `kg`) when the product was picked here; `minQty` counts in it. */
  unitLabel?: string;
}

let seq = 0;
export const newTierKey = () => `t${(seq += 1)}`;

export const emptyTier = (
  product: { id: string; sku: string; name: string; baseUnitLabel?: string },
  minQty = '1'
): TierRow => ({
  key: newTierKey(),
  productId: product.id,
  sku: product.sku,
  name: product.name,
  minQty,
  netPrice: '',
  validFrom: '',
  validTo: '',
  unitLabel: product.baseUnitLabel,
});

export { priceText } from '../price-text';

export function toTierRows(items: ReadonlyArray<PriceItemView | CounterpartyPriceView>): TierRow[] {
  return items.map(item => ({
    key: newTierKey(),
    productId: item.productId,
    sku: item.sku,
    name: item.name,
    minQty: String(item.minQty),
    netPrice: priceText(item.netPrice),
    validFrom: 'validFrom' in item ? (item.validFrom ?? '') : '',
    validTo: 'validTo' in item ? (item.validTo ?? '') : '',
  }));
}

export interface TierErrors {
  minQty?: 'invalid' | 'duplicate';
  netPrice?: 'invalid';
  validTo?: 'before';
}

const MIN_QTY_MAX = 2_147_483_647;

/** Net price: a positive number with at most 4 decimals. */
export function parseNetPrice(text: string): number | null {
  const normalized = text.replace(/\s|zł/g, '').replace(',', '.');
  if (!/^\d+(\.\d{1,4})?$/.test(normalized)) return null;
  const value = parseDecimal(normalized);
  return value !== null && value > 0 ? value : null;
}

/**
 * Client-side checks that mirror the server's: a whole positive `minQty`, a price above zero, a period that does not
 * end before it starts, and no two tiers with the same (product, minQty, validFrom) — the server refuses those too.
 */
export function validateTiers(rows: TierRow[]): Record<string, TierErrors> {
  const errors: Record<string, TierErrors> = {};
  const seen = new Map<string, string>();
  for (const row of rows) {
    const e: TierErrors = {};
    const minQty = /^\d+$/.test(row.minQty.trim()) ? Number(row.minQty) : NaN;
    if (!(minQty >= 1 && minQty <= MIN_QTY_MAX)) e.minQty = 'invalid';
    if (parseNetPrice(row.netPrice) === null) e.netPrice = 'invalid';
    if (row.validFrom && row.validTo && row.validTo < row.validFrom) e.validTo = 'before';
    if (!e.minQty) {
      const key = `${row.productId}|${minQty}|${row.validFrom}`;
      if (seen.has(key)) e.minQty = 'duplicate';
      else seen.set(key, row.key);
    }
    if (e.minQty || e.netPrice || e.validTo) errors[row.key] = e;
  }
  return errors;
}

export function toPriceItems(rows: TierRow[]): PriceItemInput[] {
  return rows.map(r => ({
    productId: r.productId,
    minQty: Number(r.minQty),
    netPrice: parseNetPrice(r.netPrice)!,
  }));
}

export function toCounterpartyPrices(rows: TierRow[]): CounterpartyPriceInput[] {
  return rows.map(r => ({
    ...{ productId: r.productId, minQty: Number(r.minQty), netPrice: parseNetPrice(r.netPrice)! },
    validFrom: r.validFrom || null,
    validTo: r.validTo || null,
  }));
}

/** Rows grouped by product in order of first appearance; tiers keep the order they were typed in. */
export function groupByProduct(rows: TierRow[]): Array<{ productId: string; sku: string; name: string; tiers: TierRow[] }> {
  const groups = new Map<string, { productId: string; sku: string; name: string; tiers: TierRow[] }>();
  for (const row of rows) {
    const group = groups.get(row.productId) ?? { productId: row.productId, sku: row.sku, name: row.name, tiers: [] };
    group.tiers.push(row);
    groups.set(row.productId, group);
  }
  return [...groups.values()];
}
