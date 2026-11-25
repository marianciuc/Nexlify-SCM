import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { DuplicatesScreen, parseDuplicatesSearch, type DuplicatesSearch } from '@/features/platform/catalog/DuplicatesScreen';

/** SCR-703 Duplikaty — `/admin/catalog/duplicates`, role CAT (vault 82); E1 `?scenario=empty`. */
export const Route = createFileRoute('/admin/catalog/duplicates/')({
  validateSearch: (search: Record<string, unknown>): DuplicatesSearch => parseDuplicatesSearch(search),
  component: DuplicatesPage,
  staticData: { crumb: { label: 'admin.nav.duplicatesCrumb' } },
});

function DuplicatesPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<DuplicatesSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <DuplicatesScreen search={search} onSearch={onSearch} />;
}
