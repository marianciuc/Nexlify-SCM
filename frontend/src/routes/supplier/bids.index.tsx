import { createFileRoute } from '@tanstack/react-router';

import { MyBidsScreen } from '@/features/supplier/bids/MyBidsScreen';

type MyBidsSearch = { dialog?: string };

/** SCR-220 Moje oferty w zapytaniach (SAL, OWN); DLG-213 Wycofaj ofertę via `?dialog=DLG-213`. */
export const Route = createFileRoute('/supplier/bids/')({
  validateSearch: (search: Record<string, unknown>): MyBidsSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: MyBidsScreen,
  staticData: { crumb: { label: 'supplier.sales.crumbs.myBids' } },
});
