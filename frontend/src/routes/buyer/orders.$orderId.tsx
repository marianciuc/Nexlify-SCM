import { createFileRoute } from '@tanstack/react-router';

import { OrderDetailScreen } from '@/features/buyer/order/OrderDetailScreen';

type OrderSearch = { dialog?: string; scenario?: string };

/** SCR-108 Zamówienie — szczegóły (BUY, OWN, CFN). Overlays DLG-104…108 / DRW-101 via `?dialog=`. */
export const Route = createFileRoute('/buyer/orders/$orderId')({
  validateSearch: (search: Record<string, unknown>): OrderSearch => ({
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
  }),
  component: OrderDetailPage,
  staticData: { crumb: { label: 'buyer.menu.orders' } },
});

function OrderDetailPage() {
  const { orderId } = Route.useParams();
  return <OrderDetailScreen key={orderId} orderId={orderId} />;
}
