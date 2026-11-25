import { createFileRoute } from '@tanstack/react-router';

import { ProductEditScreen } from '@/features/platform/catalog/ProductEditScreen';

/** SCR-707 Produkt — edycja — `/admin/catalog/products/$id`, role CAT (vault 82) + DLG-011 (`?dialog=DLG-011`). */
export const Route = createFileRoute('/admin/catalog/products/$id')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: ProductEditPage,
  staticData: { crumb: { label: 'admin.nav.productsCrumb' } },
});

function ProductEditPage() {
  const { id } = Route.useParams();
  return <ProductEditScreen productId={id} />;
}
