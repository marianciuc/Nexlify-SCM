import { createFileRoute } from '@tanstack/react-router';

import { MyOffersScreen } from '@/features/supplier/offers/MyOffersScreen';

type OffersSearch = { dialog?: string };

/** SCR-202 Moje oferty (SAL, OWN); DLG-203 via `?dialog=DLG-203`. */
export const Route = createFileRoute('/supplier/offers/')({
  validateSearch: (search: Record<string, unknown>): OffersSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: MyOffersScreen,
});
