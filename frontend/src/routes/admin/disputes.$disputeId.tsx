import { createFileRoute } from '@tanstack/react-router';

import { DisputeDetailScreen } from '@/features/platform/disputes/DisputeDetailScreen';

/** SCR-724 Spór — rozstrzygnięcie — `/admin/disputes/$disputeId`, role MOD (vault 82) + DLG-721 / DLG-107 (`?dialog=`). */
export const Route = createFileRoute('/admin/disputes/$disputeId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: DisputePage,
  staticData: { crumb: { label: 'admin.nav.disputesCrumb' } },
});

function DisputePage() {
  const { disputeId } = Route.useParams();
  return <DisputeDetailScreen disputeId={disputeId} />;
}
