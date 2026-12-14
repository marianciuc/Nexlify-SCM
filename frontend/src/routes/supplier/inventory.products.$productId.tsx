import { createFileRoute } from '@tanstack/react-router';

import { ProductCardScreen } from '@/features/warehouse/products/ProductCardScreen';

/** SCR-321 Towar — karta (+ DLG-320 / DLG-321 / DLG-302 via `?dialog=`). */
export const Route = createFileRoute('/supplier/inventory/products/$productId')({
  component: ProductRoute,
});

function ProductRoute() {
  const { productId } = Route.useParams();
  return <ProductCardScreen productId={productId} />;
}
