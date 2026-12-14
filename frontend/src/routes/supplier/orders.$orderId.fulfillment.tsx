import { createFileRoute } from '@tanstack/react-router';

import { PickingScreen } from '@/features/warehouse/picking/PickingScreen';

/** SCR-317 Kompletacja zamówienia (+ DLG-314 via `?dialog=DLG-314`; DLG-313 / DLG-207 / DLG-010 local). */
export const Route = createFileRoute('/supplier/orders/$orderId/fulfillment')({
  component: FulfillmentRoute,
  staticData: { crumb: { label: 'warehouse.crumbs.fulfillment' } },
});

function FulfillmentRoute() {
  const { orderId } = Route.useParams();
  return <PickingScreen orderId={orderId} />;
}
