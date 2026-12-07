import { lineMoney, type PurchaseOrderLine, type PurchaseOrderLineInput } from '@/api/trade';
import type { ProductView } from '@/api/warehouse/products';

import { parseDecimal } from '../../warehouse/documents/form-model';
import { priceText } from '../price-text';

/** One purchase order line as edited. */
export interface PurchaseLineDraft {
  key: string;
  id?: string;
  productId: string;
  sku: string;
  name: string;
  unit: string;
  unitLabel: string;
  baseUnit: string | null;
  baseUnitLabel: string;
  factor: number;
  quantity: string;
  /** Net price per line unit; `''` = none typed: the server proposes the last purchase price when there is one. */
  price: string;
  vatRate: string;
  receivedBase: number;
  overReceivedBase: number;
  /** The server's line values, for the line as saved. */
  serverAmounts: LineAmounts | null;
  /** Signature of the line as the server has it; `null` = not saved yet. */
  saved: string | null;
  /** The unit changed and the price (per the old unit) was dropped: shows a hint until a price is typed. */
  priceCleared: boolean;
}

export interface LineAmounts {
  net: number;
  vat: number;
  gross: number;
}

/** What the server stores of a line: any change of these makes the server's money stale. */
export const lineSignature = (l: PurchaseLineDraft) => JSON.stringify([l.productId, l.unit, l.quantity.trim(), l.price.trim()]);

/** The line is as the server has it (not edited since it was loaded or saved). */
export const isSavedLine = (l: PurchaseLineDraft) => l.saved !== null && l.saved === lineSignature(l);

let seq = 0;
const newKey = () => `p${(seq += 1)}`;

export function newPurchaseLine(product: ProductView): PurchaseLineDraft {
  return {
    key: newKey(),
    productId: product.id,
    sku: product.sku,
    name: product.name,
    unit: product.baseUnit,
    unitLabel: product.baseUnitLabel,
    baseUnit: product.baseUnit,
    baseUnitLabel: product.baseUnitLabel,
    factor: 1,
    quantity: '1',
    price: '',
    vatRate: product.vatRate,
    receivedBase: 0,
    overReceivedBase: 0,
    serverAmounts: null,
    saved: null,
    priceCleared: false,
  };
}

export function purchaseLineFromServer(line: PurchaseOrderLine): PurchaseLineDraft {
  const draft: PurchaseLineDraft = {
    key: newKey(),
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
    price: line.netPrice == null ? '' : priceText(line.netPrice),
    vatRate: line.vatRate ?? '23',
    receivedBase: line.receivedBase,
    overReceivedBase: line.overReceivedBase,
    serverAmounts:
      line.lineNet == null || line.lineVat == null || line.lineGross == null
        ? null
        : { net: line.lineNet, vat: line.lineVat, gross: line.lineGross },
    saved: null,
    priceCleared: false,
  };
  return { ...draft, saved: lineSignature(draft) };
}

export const quantityOf = (line: Pick<PurchaseLineDraft, 'quantity'>): number | null => {
  const n = Number(line.quantity.trim());
  return Number.isInteger(n) && n > 0 ? n : null;
};

/** `undefined` = nothing typed; `null` = typed but not a positive number. */
export const priceOf = (line: Pick<PurchaseLineDraft, 'price'>): number | null | undefined => {
  if (!line.price.trim()) return undefined;
  const n = parseDecimal(line.price);
  return n !== null && n > 0 ? n : null;
};

export const lineInvalid = (line: PurchaseLineDraft) => quantityOf(line) === null || priceOf(line) === null;

const round2 = (v: number) => Math.round(v * 100) / 100;

/** Net, VAT and gross computed here (integer grosze, HALF_EVEN like the server): an estimate. */
export function estimateAmounts(line: PurchaseLineDraft): LineAmounts | null {
  const q = quantityOf(line);
  const p = priceOf(line);
  if (q === null || !p) return null;
  return lineMoney(p, q, 0, Number.parseFloat(line.vatRate) || 0);
}

/** Money of a line: the server's values while the line is as saved, else the estimate (`estimate: true`). */
export function lineValue(line: PurchaseLineDraft): (LineAmounts & { estimate: boolean }) | null {
  if (isSavedLine(line) && line.serverAmounts) return { ...line.serverAmounts, estimate: false };
  const e = estimateAmounts(line);
  return e ? { ...e, estimate: true } : null;
}

/** Absent `netPrice` = the server proposes the last purchase price (this supplier's, else any supplier's). */
export const toPurchaseLineInput = (line: PurchaseLineDraft): PurchaseOrderLineInput => ({
  productId: line.productId,
  unit: line.unit,
  quantity: quantityOf(line) ?? 0,
  ...(priceOf(line) ? { netPrice: priceOf(line)! } : {}),
});

export const sumPurchaseLines = (lines: PurchaseLineDraft[]) => {
  const parts = lines.map(estimateAmounts);
  const add = (pick: keyof LineAmounts) => round2(parts.reduce((sum, p) => sum + (p ? p[pick] : 0), 0));
  return { net: add('net'), vat: add('vat'), gross: add('gross'), unpriced: parts.filter(p => p === null).length };
};
