import type { FulfillmentOrder } from '@/api/warehouse';

export interface OrderTotals {
  linesDone: number;
  linesTotal: number;
  /** 0–100 by quantity. */
  percent: number;
  weightKg: number;
  palletPlaces: number;
  /** First line picked short (S1 partial pick). */
  shortLine: { productName: string; missing: number } | null;
  pendingLines: number;
}

export function orderTotals(order: FulfillmentOrder): OrderTotals {
  const quantity = order.lines.reduce((sum, l) => sum + l.quantity, 0);
  const picked = order.lines.reduce((sum, l) => sum + Math.min(l.picked, l.quantity), 0);
  const unitsWeight = order.units.reduce((sum, u) => sum + u.weightKg, 0);
  const short = order.lines.find(l => l.status === 'PARTIAL');
  return {
    linesDone: order.lines.filter(l => l.status === 'PICKED').length,
    linesTotal: order.lines.length,
    percent: quantity > 0 ? Math.round((picked / quantity) * 100) : 0,
    weightKg: order.units.length > 0 ? unitsWeight : order.weightKg,
    palletPlaces: order.units.filter(u => u.type === 'EUR_PALLET').length,
    shortLine: short
      ? { productName: short.productName, missing: short.quantity - short.picked }
      : null,
    pendingLines: order.lines.filter(l => l.status === 'PENDING').length,
  };
}
