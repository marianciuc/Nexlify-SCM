import { createFileRoute } from '@tanstack/react-router';

import { VehicleTypesScreen } from '@/features/logistics/fleet/VehicleTypesScreen';

/** SCR-410 Typy pojazdów (+ DLG-407 via ?dialog=DLG-407). */
export const Route = createFileRoute('/logistics/fleet/types')({
  component: VehicleTypesScreen,
  staticData: { crumb: { label: 'logistics.vehicleTypes.title' } },
});
