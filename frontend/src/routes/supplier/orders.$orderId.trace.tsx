import { createFileRoute } from '@tanstack/react-router';

import { OrderTraceScreen } from '@/features/warehouse/batches/OrderTraceScreen';

/** SCR-305 Śledzenie zamówienia wstecz. */
export const Route = createFileRoute('/supplier/orders/$orderId/trace')({
  component: OrderTraceRoute,
  staticData: { crumb: { label: 'warehouse.orderTrace.crumb' } },
});

function OrderTraceRoute() {
  const { orderId } = Route.useParams();
  return <OrderTraceScreen orderId={orderId} />;
}
