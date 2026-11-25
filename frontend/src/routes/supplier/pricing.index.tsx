import { createFileRoute } from '@tanstack/react-router';

import { PriceListsScreen } from '@/features/supplier/pricing/PriceListsScreen';

type PricingSearch = { dialog?: string };

/** SCR-204 Cenniki (SAL, OWN); DLG-204 via `?dialog=DLG-204`. */
export const Route = createFileRoute('/supplier/pricing/')({
  validateSearch: (search: Record<string, unknown>): PricingSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: PriceListsScreen,
});
