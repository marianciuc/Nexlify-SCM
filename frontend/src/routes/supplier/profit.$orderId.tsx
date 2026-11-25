import { createFileRoute } from '@tanstack/react-router';

import { OrderProfitScreen } from '@/features/supplier/profit/OrderProfitScreen';

/** SCR-223 Rentowność zamówienia (SAL, OWN, CFN). */
export const Route = createFileRoute('/supplier/profit/$orderId')({
  component: OrderProfitRoute,
});

function OrderProfitRoute() {
  const { orderId } = Route.useParams();
  return <OrderProfitScreen orderId={orderId} />;
}
