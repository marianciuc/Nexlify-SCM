import { createFileRoute } from '@tanstack/react-router';

import { BidFormScreen } from '@/features/supplier/bids/BidFormScreen';

type BidSearch = { dialog?: string };

/** SCR-219 Formularz oferty (SAL, OWN); DLG-212 Zamiennik is URL-addressable (`?dialog=DLG-212`). */
export const Route = createFileRoute('/supplier/bids/$rfqId/submit')({
  validateSearch: (search: Record<string, unknown>): BidSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: BidFormRoute,
  staticData: { crumb: { label: 'supplier.sales.crumbs.submit' } },
});

function BidFormRoute() {
  const { rfqId } = Route.useParams();
  return <BidFormScreen key={rfqId} rfqId={rfqId} />;
}
