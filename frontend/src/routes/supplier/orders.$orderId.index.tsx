import { createFileRoute } from '@tanstack/react-router';

import { SalesOrderDetailScreen } from '@/features/supplier/orders/SalesOrderDetailScreen';

type SalesOrderSearch = { dialog?: string };

/**
 * SCR-214 Zamówienie sprzedaży — szczegóły (SAL, OWN, CFN); DLG-208 / DLG-209 via `?dialog=`.
 * An index route so `/fulfillment` and `/trace` (warehouse) stay siblings, not children without an outlet.
 */
export const Route = createFileRoute('/supplier/orders/$orderId/')({
  validateSearch: (search: Record<string, unknown>): SalesOrderSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: SalesOrderRoute,
});

function SalesOrderRoute() {
  const { orderId } = Route.useParams();
  return <SalesOrderDetailScreen orderId={orderId} />;
}
