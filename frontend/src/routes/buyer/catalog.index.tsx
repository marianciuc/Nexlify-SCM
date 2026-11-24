import { createFileRoute } from '@tanstack/react-router';

import { CatalogScreen } from '@/features/buyer/catalog/CatalogScreen';

/** SCR-102 Katalog produktów (BUY, OWN). Search, facets and view live in the URL. */
export const Route = createFileRoute('/buyer/catalog/')({
  component: CatalogPage,
});

function CatalogPage() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return (
    <CatalogScreen
      search={search}
      onSearchChange={(patch) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true })}
    />
  );
}
