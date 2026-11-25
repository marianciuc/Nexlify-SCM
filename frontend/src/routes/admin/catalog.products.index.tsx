import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { ProductsScreen, parseProductsSearch, type ProductsSearch } from '@/features/platform/catalog/ProductsScreen';

/** SCR-706 Produkty katalogu — `/admin/catalog/products`, role CAT (vault 82). */
export const Route = createFileRoute('/admin/catalog/products/')({
  validateSearch: (search: Record<string, unknown>): ProductsSearch => parseProductsSearch(search),
  component: ProductsPage,
  staticData: { crumb: { label: 'admin.nav.productsCrumb' } },
});

function ProductsPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<ProductsSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <ProductsScreen search={search} onSearch={onSearch} />;
}
