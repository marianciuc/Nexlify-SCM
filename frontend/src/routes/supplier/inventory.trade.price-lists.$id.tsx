import { createFileRoute } from '@tanstack/react-router';

import { PriceListScreen } from '@/features/trade/pricing/PriceListScreen';

/** SCR-T05 Cennik (`new` = a new price list). */
export const Route = createFileRoute('/supplier/inventory/trade/price-lists/$id')({
  component: PriceListRoute,
});

function PriceListRoute() {
  const { id } = Route.useParams();
  return <PriceListScreen priceListId={id} />;
}
