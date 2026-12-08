import { createFileRoute } from '@tanstack/react-router';

import { ProductAnalysisScreen } from '@/features/analysis/product/ProductAnalysisScreen';

/** SCR-A02 Produkt — prognoza i obliczenia. Addressed by the product id. */
export const Route = createFileRoute('/supplier/inventory/analysis/products/$productId')({
  component: ProductRoute,
});

function ProductRoute() {
  const { productId } = Route.useParams();
  return <ProductAnalysisScreen productId={productId} />;
}
