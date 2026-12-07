import {
  lineMoney,
  type PriceSource,
  type ResolvedLine,
  type SalesOrderLine,
  type SalesOrderLineInput,
} from '@/api/trade';
import type { ProductView } from '@/api/warehouse/products';

import { parseDecimal } from '../../warehouse/documents/form-model';
import { priceText } from '../price-text';

/** One order line as edited: text fields stay text until the form is saved. */
export interface SalesLineDraft {
  key: string;
  /** Server id of a loaded line (not sent). */
  id?: string;
  productId: string;
  sku: string;
  name: string;
  /** Code of the line unit (`szt`, `karton`). */
  unit: string;
  /** Label of the line unit, shown next to the quantity. */
  unitLabel: string;
  /** Base unit of the product (code and label) when known. */
  baseUnit: string | null;
  baseUnitLabel: string;
  /** Base units in one line unit. */
  factor: number;
  quantity: string;
  /** Base units already issued (a loaded order). */
  issuedBase: number;
  /** Net price per line unit as typed or resolved; `''` = none yet. */
  price: string;
  /** The user typed the price: it is sent as `netPrice` and the source is MANUAL. Otherwise the server resolves it. */
  manual: boolean;
  source: PriceSource | null;
  /** Line discount %, text. */
  discount: string;
  vatRate: string;
  /** Cost per line unit when the role may see cost. */
  unitCost: number | null;
  /** Server margin (read-only view), used when there is no cost to compute from. */
  serverMargin: number | null;
  hasCost: boolean;
  /** Availability in base units, from the server (absent on a line that was not saved yet). */
  availableNow: number | null;
  availableAfterOthers: number | null;
  /** The server's flag (it sums the same product over all lines); only valid while the quantity is as saved. */
  serverShortage: boolean | null;
  /** The server's line values, for the line as saved. */
  serverAmounts: LineAmounts | null;
  /** Signatures of the line as the server has it; `null` = not saved yet. */
  saved: { all: string; qty: string } | null;
  /** The unit changed and the typed price (per the old unit) was dropped: shows a hint until a price is typed. */
  priceCleared: boolean;
}

export interface LineAmounts {
  net: number;
  vat: number;
  gross: number;
}

let seq = 0;
export const newLineKey = () => `l${(seq += 1)}`;

export { priceText };

export function newLine(product: ProductView): SalesLineDraft {
  return {
    key: newLineKey(),
    productId: product.id,
    sku: product.sku,
    name: product.name,
    unit: product.baseUnit,
    unitLabel: product.baseUnitLabel,
    baseUnit: product.baseUnit,
    baseUnitLabel: product.baseUnitLabel,
    factor: 1,
    quantity: '1',
    issuedBase: 0,
    price: '',
    manual: false,
    source: null,
    discount: '',
    vatRate: product.vatRate,
    unitCost: null,
    serverMargin: null,
    hasCost: false,
    availableNow: null,
    availableAfterOthers: null,
    serverShortage: null,
    serverAmounts: null,
    saved: null,
    priceCleared: false,
  };
}

/** What the server stores of a line: any change of these makes server-side values (money, shortage) stale. */
export const lineSignature = (l: SalesLineDraft) =>
  JSON.stringify([l.productId, l.unit, l.quantity.trim(), l.price.trim(), l.manual, l.discount.trim()]);
const quantitySignature = (l: SalesLineDraft) => JSON.stringify([l.productId, l.unit, l.quantity.trim()]);

/** The line is as the server has it (not edited since it was loaded or saved). */
export const isSavedLine = (l: SalesLineDraft) => l.saved !== null && l.saved.all === lineSignature(l);

/** A line of a loaded order. A stored MANUAL price stays manual: it is sent back, not re-resolved. */
export function lineFromServer(line: SalesOrderLine): SalesLineDraft {
  const draft: SalesLineDraft = {
    key: newLineKey(),
    id: line.id,
    productId: line.productId,
    sku: line.sku,
    name: line.name,
    unit: line.unit,
    unitLabel: line.unit,
    baseUnit: line.quantity > 0 && line.baseQuantity === line.quantity ? line.unit : null,
    baseUnitLabel: line.unit,
    factor: line.quantity > 0 ? line.baseQuantity / line.quantity : 1,
    quantity: String(line.quantity),
    issuedBase: line.issuedBase,
    price: line.netPrice == null ? '' : priceText(line.netPrice),
    manual: line.priceSource === 'MANUAL' && line.netPrice != null,
    source: line.priceSource ?? null,
    discount: line.discountPct ? priceText(line.discountPct) : '',
    vatRate: line.vatRate ?? '23',
    unitCost: line.unitCost ?? null,
    serverMargin: line.marginPct ?? null,
    hasCost: line.unitCost != null || line.marginPct != null || line.belowCost != null,
    availableNow: line.availableNow ?? null,
    availableAfterOthers: line.availableAfterOtherOrders ?? null,
    serverShortage: line.shortage ?? null,
    serverAmounts:
      line.lineNet == null || line.lineVat == null || line.lineGross == null
        ? null
        : { net: line.lineNet, vat: line.lineVat, gross: line.lineGross },
    saved: null,
    priceCleared: false,
  };
  return { ...draft, saved: { all: lineSignature(draft), qty: quantitySignature(draft) } };
}

/** The resolver's answer for a line the user did not price by hand. */
export function applyResolved(line: SalesLineDraft, r: ResolvedLine): SalesLineDraft {
  return {
    ...line,
    price: r.unitNetPrice == null ? '' : priceText(r.unitNetPrice),
    source: r.unitNetPrice == null ? null : (r.priceSource ?? null),
    vatRate: r.vatRate ?? line.vatRate,
    unitCost: r.unitCost ?? null,
    hasCost: r.unitCost != null || r.belowCost != null,
  };
}

export const quantityOf = (line: Pick<SalesLineDraft, 'quantity'>): number | null => {
  const n = Number(line.quantity.trim());
  return Number.isInteger(n) && n > 0 ? n : null;
};

export const priceOf = (line: Pick<SalesLineDraft, 'price'>): number | null => {
  const n = parseDecimal(line.price);
  return n !== null && n > 0 ? n : null;
};

export const discountOf = (line: Pick<SalesLineDraft, 'discount'>): number | null => {
  if (!line.discount.trim()) return 0;
  const n = parseDecimal(line.discount);
  return n !== null && n >= 0 && n <= 100 ? n : null;
};

export interface LineErrors {
  quantity?: boolean;
  price?: boolean;
  discount?: boolean;
}

export function lineErrors(line: SalesLineDraft): LineErrors {
  return {
    quantity: quantityOf(line) === null,
    price: line.manual && priceOf(line) === null,
    discount: discountOf(line) === null,
  };
}

const round2 = (v: number) => Math.round(v * 100) / 100;
const vatPct = (line: Pick<SalesLineDraft, 'vatRate'>) => Number.parseFloat(line.vatRate) || 0;

/** Net, VAT and gross of a line computed here (integer grosze, HALF_EVEN like the server): an estimate. */
export function estimateAmounts(line: SalesLineDraft): LineAmounts | null {
  const q = quantityOf(line);
  const p = priceOf(line);
  const d = discountOf(line);
  if (q === null || p === null || d === null) return null;
  return lineMoney(p, q, d, vatPct(line));
}

/**
 * Money of a line: the server's values while the line is as saved, else the estimate (`estimate: true`, shown
 * as "szacunkowo").
 */
export function lineValue(line: SalesLineDraft): (LineAmounts & { estimate: boolean }) | null {
  if (isSavedLine(line) && line.serverAmounts) return { ...line.serverAmounts, estimate: false };
  const e = estimateAmounts(line);
  return e ? { ...e, estimate: true } : null;
}

/** Margin % and the below-cost flag; only for a line that carries cost (cost roles). */
export function lineMargin(line: SalesLineDraft): { pct: number | null; belowCost: boolean } | null {
  if (!line.hasCost) return null;
  const p = priceOf(line);
  const d = discountOf(line) ?? 0;
  if (p !== null && line.unitCost != null) {
    const effective = p * (1 - d / 100);
    return {
      pct: effective > 0 ? Math.round(((effective - line.unitCost) / effective) * 1000) / 10 : null,
      belowCost: effective < line.unitCost,
    };
  }
  return { pct: line.serverMargin, belowCost: false };
}

/** The line asks for more than what is left once the other open orders took their share. */
export function isShort(line: SalesLineDraft): boolean {
  // the server flag counts the same product over all lines; valid while the quantity is as saved
  if (line.serverShortage !== null && line.saved?.qty === quantitySignature(line)) return line.serverShortage;
  const q = quantityOf(line);
  if (q === null || line.availableAfterOthers === null) return false;
  return line.availableAfterOthers < q * line.factor - line.issuedBase;
}

export function toLineInput(line: SalesLineDraft): SalesOrderLineInput {
  const discount = discountOf(line) ?? 0;
  return {
    productId: line.productId,
    unit: line.unit,
    quantity: quantityOf(line) ?? 0,
    // Only a price the user typed goes out: absent, the server resolves it (counterparty price, list, base price,
    // less the counterparty discount); present, the line becomes MANUAL.
    ...(line.manual && priceOf(line) !== null ? { netPrice: priceOf(line)! } : {}),
    ...(discount > 0 ? { discountPct: discount } : {}),
  };
}

export const sumLines = (lines: SalesLineDraft[]) => {
  const parts = lines.map(estimateAmounts);
  const add = (pick: keyof LineAmounts) => round2(parts.reduce((sum, p) => sum + (p ? p[pick] : 0), 0));
  return { net: add('net'), vat: add('vat'), gross: add('gross'), unpriced: parts.filter(p => p === null).length };
};
