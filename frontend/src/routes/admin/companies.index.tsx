import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { CompaniesScreen, parseCompaniesListSearch, type CompaniesListSearch } from '@/features/platform/companies/CompaniesScreen';

/** SCR-721 Firmy — `/admin/companies`, roles MOD ADM VER (vault 82). */
export const Route = createFileRoute('/admin/companies/')({
  validateSearch: (search: Record<string, unknown>): CompaniesListSearch => parseCompaniesListSearch(search),
  component: CompaniesPage,
  staticData: { crumb: { label: 'admin.nav.companiesCrumb' } },
});

function CompaniesPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<CompaniesListSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <CompaniesScreen search={search} onSearch={onSearch} />;
}
