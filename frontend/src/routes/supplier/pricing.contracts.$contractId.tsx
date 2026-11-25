import { createFileRoute } from '@tanstack/react-router';

import { ContractDetailScreen } from '@/features/supplier/contracts/ContractDetailScreen';

type ContractSearch = { dialog?: string };

/** SCR-216 Umowa — szczegóły (SAL, OWN); DLG-210 / DLG-011 via `?dialog=`. */
export const Route = createFileRoute('/supplier/pricing/contracts/$contractId')({
  validateSearch: (search: Record<string, unknown>): ContractSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: ContractRoute,
});

function ContractRoute() {
  const { contractId } = Route.useParams();
  return <ContractDetailScreen contractId={contractId} />;
}
