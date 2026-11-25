import { createFileRoute } from '@tanstack/react-router';

import { DepotsScreen } from '@/features/logistics/depots/DepotsScreen';

/** SCR-412 Bazy (depoty) (+ DLG-409 via ?dialog=DLG-409). */
export const Route = createFileRoute('/logistics/depots')({
  component: DepotsScreen,
  staticData: { crumb: { label: 'logistics.fleetList.depotsLink' } },
});
