import { createFileRoute } from '@tanstack/react-router';

import { RfqDetailScreen } from '@/features/supplier/bids/RfqDetailScreen';

type RfqSearch = { dialog?: string };

/** SCR-218 Zapytanie — szczegóły (SAL, OWN); DLG-211 is URL-addressable (`?dialog=DLG-211`). */
export const Route = createFileRoute('/supplier/bids/board/$rfqId')({
  validateSearch: (search: Record<string, unknown>): RfqSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: RfqDetailRoute,
});

function RfqDetailRoute() {
  const { rfqId } = Route.useParams();
  return <RfqDetailScreen rfqId={rfqId} />;
}
