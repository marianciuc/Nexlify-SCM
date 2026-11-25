import { createFileRoute, useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { DisputesScreen, parseDisputesSearch, type DisputesSearch } from '@/features/platform/disputes/DisputesScreen';

/** SCR-723 Spory — `/admin/disputes`, role MOD (vault 82). */
export const Route = createFileRoute('/admin/disputes/')({
  validateSearch: (search: Record<string, unknown>): DisputesSearch => parseDisputesSearch(search),
  component: DisputesPage,
  staticData: { crumb: { label: 'admin.nav.disputesCrumb' } },
});

function DisputesPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const onSearch = React.useCallback(
    (patch: Partial<DisputesSearch>) => void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true }),
    [navigate]
  );
  return <DisputesScreen search={search} onSearch={onSearch} />;
}
