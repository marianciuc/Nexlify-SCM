import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { CommissionsScreen, parseCommissionsSearch, type CommissionsSearch } from '@/features/finance/commissions/CommissionsScreen';

/** SCR-602 Naliczenia prowizji — `/admin/finance/commissions`, role FIN (vault 82) + DLG-010 invoice preview. */
export const Route = createFileRoute('/admin/finance/commissions')({
  validateSearch: (search: Record<string, unknown>): CommissionsSearch & { dialog?: string } => ({
    ...parseCommissionsSearch(search),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: CommissionsPage,
  staticData: { crumb: { label: 'finance.nav.commissionsCrumb' } },
});

function CommissionsPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<CommissionsSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <CommissionsScreen search={search} onSearch={onSearch} />;
}
