import { useCan } from '@/lib/access';
import { formatNumber } from '@/lib/format';

/**
 * What the signed-in role may do in the direct sales and purchases screens. Display only — the server answers 403
 * and cuts price keys from the JSON of a plain operator; a screen shows nothing for a key that is absent.
 */
export function useTradeAccess() {
  return {
    canRead: useCan('trade.read'),
    canManageCounterparties: useCan('counterparty.manage'),
    canManageSales: useCan('sales.manage'),
    canManagePurchases: useCan('purchase.manage'),
    canReport: useCan('trade.report'),
    /** The PDF of a purchase order (it prints prices). */
    canPdf: useCan('purchase.pdf'),
    /** "Wydaj" / "Przyjmij" create a stock document. */
    canManageDocs: useCan('warehouseDocs.manage'),
    /** Trade prices, margins and turnover are visible. */
    canSeePrices: useCan('trade.price.view'),
  };
}

export type TradeAccess = ReturnType<typeof useTradeAccess>;

/** Paths of the trade screens (`/supplier/inventory/trade/…`). */
export const TRADE_PATHS = {
  counterparties: '/supplier/inventory/trade/counterparties',
  newCounterparty: '/supplier/inventory/trade/counterparties/new',
  counterparty: (id: string) => `/supplier/inventory/trade/counterparties/${encodeURIComponent(id)}`,
  priceLists: '/supplier/inventory/trade/price-lists',
  priceList: (id: string) => `/supplier/inventory/trade/price-lists/${encodeURIComponent(id)}`,
  salesOrders: '/supplier/inventory/trade/sales-orders',
  salesOrder: (id: string) => `/supplier/inventory/trade/sales-orders/${encodeURIComponent(id)}`,
  purchaseOrders: '/supplier/inventory/trade/purchase-orders',
  purchaseOrder: (id: string) => `/supplier/inventory/trade/purchase-orders/${encodeURIComponent(id)}`,
  reports: '/supplier/inventory/trade/reports',
  invoices: '/supplier/inventory/trade/invoices',
  /** By id: a number contains slashes. */
  invoice: (id: string) => `/supplier/inventory/trade/invoices/${encodeURIComponent(id)}`,
} as const;

/** Trade prices are PLN net by design: the one place that spells the currency of price inputs and labels. */
export const PRICE_CURRENCY = 'zł';

/** Net unit price: 2 to 4 decimals (`12,50 zł`, `12,4375 zł`). Absent (`null` / `undefined`) = nothing, never a dash. */
export function formatNetPrice(value: number | string | null | undefined): string | null {
  if (value === null || value === undefined) return null;
  return `${formatNumber(value, { minimumFractionDigits: 2, maximumFractionDigits: 4 })} ${PRICE_CURRENCY}`;
}
