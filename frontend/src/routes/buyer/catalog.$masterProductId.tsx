import { createFileRoute } from '@tanstack/react-router';

import { ProductScreen } from '@/features/buyer/product/ProductScreen';

/** SCR-103 Karta produktu (BUY, OWN). `?merged=` is set by the 301 from a merged product (S2). */
export const Route = createFileRoute('/buyer/catalog/$masterProductId')({
  validateSearch: (search: Record<string, unknown>): { merged?: string } =>
    typeof search.merged === 'string' && search.merged ? { merged: search.merged } : {},
  component: ProductPage,
});

function ProductPage() {
  const { masterProductId } = Route.useParams();
  const { merged } = Route.useSearch();
  return <ProductScreen key={masterProductId} masterProductId={masterProductId} mergedFrom={merged} />;
}
