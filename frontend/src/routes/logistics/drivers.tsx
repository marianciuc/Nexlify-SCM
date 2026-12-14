import { createFileRoute } from '@tanstack/react-router';

import { DriversScreen } from '@/features/logistics/drivers/DriversScreen';

/** SCR-411 Kierowcy (+ DLG-408 via ?dialog=DLG-408). */
export const Route = createFileRoute('/logistics/drivers')({
  component: DriversScreen,
  staticData: { crumb: { label: 'logistics.driverList.title' } },
});
