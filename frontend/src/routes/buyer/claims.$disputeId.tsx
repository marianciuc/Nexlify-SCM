import { createFileRoute } from '@tanstack/react-router';

import { DisputeDetailScreen } from '@/features/buyer/disputes/DisputeDetailScreen';

/** SCR-123 Spór — szczegóły (BUY, OWN). `?scenario=open|review|accepted|credit|refund` = S1–S5 in fixture mode. */
export const Route = createFileRoute('/buyer/claims/$disputeId')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: DisputeDetailPage,
});

function DisputeDetailPage() {
  const { disputeId } = Route.useParams();
  return <DisputeDetailScreen key={disputeId} disputeId={disputeId} />;
}
