import { createFileRoute } from '@tanstack/react-router';

import { PurchaseOrderScreen } from '@/features/trade/purchase/PurchaseOrderScreen';

/** SCR-T09 Zamówienie do dostawcy. */
export const Route = createFileRoute('/supplier/inventory/trade/purchase-orders/$id')({
  component: PurchaseOrderRoute,
});

function PurchaseOrderRoute() {
  const { id } = Route.useParams();
  return <PurchaseOrderScreen orderId={id} />;
}
