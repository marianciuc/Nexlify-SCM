import { createFileRoute } from '@tanstack/react-router';

import { SalesOrderScreen } from '@/features/trade/sales/SalesOrderScreen';

/** SCR-T07 Zamówienie klienta. */
export const Route = createFileRoute('/supplier/inventory/trade/sales-orders/$id')({
  component: SalesOrderRoute,
});

function SalesOrderRoute() {
  const { id } = Route.useParams();
  return <SalesOrderScreen orderId={id} />;
}
