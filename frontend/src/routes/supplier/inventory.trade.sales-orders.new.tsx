import { createFileRoute } from '@tanstack/react-router';

import { NEW_ORDER, SalesOrderScreen } from '@/features/trade/sales/SalesOrderScreen';

/** SCR-T07 Nowe zamówienie klienta. */
export const Route = createFileRoute('/supplier/inventory/trade/sales-orders/new')({
  component: () => <SalesOrderScreen orderId={NEW_ORDER} />,
  staticData: { crumb: { label: 'trade.sales.crumbs.new' } },
});
