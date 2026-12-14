import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { AttributesScreen, parseAttributesSearch, type AttributesSearch } from '@/features/platform/catalog/AttributesScreen';

/** SCR-705 Atrybuty kategorii — `/admin/catalog/attributes`, role CAT (vault 82) + DLG-705 (`?dialog=DLG-705[&attribute=…]`). */
export const Route = createFileRoute('/admin/catalog/attributes')({
  validateSearch: (search: Record<string, unknown>): AttributesSearch => parseAttributesSearch(search),
  component: AttributesPage,
  staticData: { crumb: { label: 'admin.nav.attributesCrumb' } },
});

function AttributesPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    // Opening DLG-705 pushes a history entry (Back closes it); everything else replaces.
    (patch: Partial<AttributesSearch>) =>
      void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: !patch.dialog, resetScroll: false }),
    [navigate]
  );
  return <AttributesScreen search={search} onSearch={onSearch} />;
}
