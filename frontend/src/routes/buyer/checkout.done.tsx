import { createFileRoute } from '@tanstack/react-router';

import { PlacedScreen } from '@/features/buyer/checkout/PlacedScreen';

type PlacedSearch = { group?: string; dialog?: string };

/** SCR-106 Zamówienia złożone (BUY, OWN). `?group=` = checkout group; `?dialog=DLG-108` opens the payment. */
export const Route = createFileRoute('/buyer/checkout/done')({
  validateSearch: (search: Record<string, unknown>): PlacedSearch => ({
    ...(typeof search.group === 'string' && search.group ? { group: search.group } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: PlacedPage,
  staticData: { crumb: { label: 'buyer.placed.crumb' } },
});

function PlacedPage() {
  const { group } = Route.useSearch();
  return <PlacedScreen groupId={group} />;
}
