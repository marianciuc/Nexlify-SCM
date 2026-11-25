import * as React from 'react';

import { toGrosze } from '@/api/catalog/offers-pricing';
import type { BuyerInvoice } from '@/api/orders/buyer-docs-types';
import { usePurchaseOrdersQuery } from '@/api/orders/purchase-queries';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { intlLocale } from '@/lib/format';

import { PayOrderDialog } from '../payment/PayOrderDialog';

const DAY = 24 * 3600 * 1000;

/** Clickable KpiCard wrapper (Figma KpiCard as a link, 84 SCR-101.02/.03). */
export const KPI_LINK =
  'block rounded-xl text-left transition-shadow hover:shadow-sm focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none [&>[data-slot=kpi-card]]:h-full';

/** Invoices with something left to pay (ISSUED / PARTIALLY_PAID / OVERDUE). */
export const isOpenInvoice = (i: Pick<BuyerInvoice, 'status' | 'balance'>) =>
  (i.status === 'ISSUED' || i.status === 'PARTIALLY_PAID' || i.status === 'OVERDUE') && toGrosze(i.balance) > 0;

/** Whole days from `iso` to now (positive = past). */
export const daysSince = (iso: string, now = Date.now()) => Math.max(0, Math.floor((now - Date.parse(iso)) / DAY));
/** Whole days from now to `iso` (positive = future). */
export const daysUntil = (iso: string, now = Date.now()) => Math.ceil((Date.parse(iso) - now) / DAY);

export const monthName = (iso: string, style: 'long' | 'short' = 'long') =>
  new Intl.DateTimeFormat(intlLocale(), { month: style, timeZone: 'Europe/Warsaw' }).format(new Date(iso)).replace('.', '');

/**
 * DLG-108 "Opłać zamówienie" opened from invoice screens (84 SCR-109.02 / SCR-110.01 / SCR-125.01). The dialog
 * is order-level (GOODS + TRANSPORT), so it is opened with the order of the chosen invoice.
 */
export function usePayOrderDialog() {
  const dialog = useUrlDialog('DLG-108');
  const orders = usePurchaseOrdersQuery();
  const [orderId, setOrderId] = React.useState<string | null>(null);
  const order = orders.data?.find((o) => o.id === orderId) ?? null;
  const open = React.useCallback(
    (id: string) => {
      setOrderId(id);
      dialog.openDialog();
    },
    [dialog]
  );
  const element = <PayOrderDialog open={dialog.open && Boolean(order)} onOpenChange={dialog.onOpenChange} order={order} />;
  return { open, element };
}
