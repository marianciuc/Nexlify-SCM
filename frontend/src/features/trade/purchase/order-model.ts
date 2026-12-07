import type { PurchaseOrderLine, PurchaseOrderLineInput } from '@/api/trade';
import type { ProductView } from '@/api/warehouse/products';

import { parseDecimal } from '../../warehouse/documents/form-model';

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
}

let seq = 0;
const newKey = () => `p${(seq += 1)}`;
const priceText = (value: number) => String(value).replace('.', ',');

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
  };
}

export function purchaseLineFromServer(line: PurchaseOrderLine): PurchaseLineDraft {
  return {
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
  };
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

export function lineAmounts(line: PurchaseLineDraft): { net: number; vat: number; gross: number } | null {
  const q = quantityOf(line);
  const p = priceOf(line);
  if (q === null || !p) return null;
  const net = round2(p * q);
  const vat = round2(net * ((Number.parseFloat(line.vatRate) || 0) / 100));
  return { net, vat, gross: round2(net + vat) };
}

/** Absent `netPrice` = the server proposes the last purchase price (this supplier's, else any supplier's). */
export const toPurchaseLineInput = (line: PurchaseLineDraft): PurchaseOrderLineInput => ({
  productId: line.productId,
  unit: line.unit,
  quantity: quantityOf(line) ?? 0,
  ...(priceOf(line) ? { netPrice: priceOf(line)! } : {}),
});

export const sumPurchaseLines = (lines: PurchaseLineDraft[]) => {
  const parts = lines.map(lineAmounts);
  const add = (pick: 'net' | 'vat' | 'gross') => round2(parts.reduce((sum, p) => sum + (p ? p[pick] : 0), 0));
  return { net: add('net'), vat: add('vat'), gross: add('gross'), unpriced: parts.filter(p => p === null).length };
};
