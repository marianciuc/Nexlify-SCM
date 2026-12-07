import { createFileRoute } from '@tanstack/react-router';

import { SalesOrdersScreen } from '@/features/trade/sales/SalesOrdersScreen';

/** SCR-T06 Zamówienia klientów. */
export const Route = createFileRoute('/supplier/inventory/trade/sales-orders/')({
  component: SalesOrdersScreen,
});
