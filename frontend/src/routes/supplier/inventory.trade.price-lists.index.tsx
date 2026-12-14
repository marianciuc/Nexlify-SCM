import { createFileRoute } from '@tanstack/react-router';

import { PriceListsScreen } from '@/features/trade/pricing/PriceListsScreen';

/** SCR-T04 Cenniki. */
export const Route = createFileRoute('/supplier/inventory/trade/price-lists/')({
  component: PriceListsScreen,
});
