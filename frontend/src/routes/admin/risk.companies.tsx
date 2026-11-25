import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { CompaniesRiskScreen, parseCompaniesSearch, type CompaniesSearch } from '@/features/finance/risk/CompaniesRiskScreen';

/** SCR-607 Oceny ryzyka firm — `/admin/risk/companies`, roles FIN MOD (vault 82). */
export const Route = createFileRoute('/admin/risk/companies')({
  validateSearch: (search: Record<string, unknown>): CompaniesSearch => parseCompaniesSearch(search),
  component: CompaniesRiskPage,
  staticData: { crumb: { label: 'finance.nav.companiesCrumb' } },
});

function CompaniesRiskPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<CompaniesSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <CompaniesRiskScreen search={search} onSearch={onSearch} />;
}
