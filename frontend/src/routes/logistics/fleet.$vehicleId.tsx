import { createFileRoute, redirect } from '@tanstack/react-router';

import { INITIAL_VEHICLES } from '@/api/logistics';
import { VehicleDetailScreen } from '@/features/logistics/fleet/VehicleDetailScreen';

/** Legacy demo ids (`veh-01`…) map to the fleet of the Figma demo set. */
const LEGACY_ID = /^veh-0*(\d+)$/;

/** SCR-409 Pojazd — szczegóły (+ DLG-406 edit via ?dialog=DLG-406). */
export const Route = createFileRoute('/logistics/fleet/$vehicleId')({
  beforeLoad: ({ params }) => {
    const legacy = LEGACY_ID.exec(params.vehicleId);
    const target = legacy ? INITIAL_VEHICLES[Number(legacy[1]) - 1] : undefined;
    if (target) {
      throw redirect({ to: '/logistics/fleet/$vehicleId', params: { vehicleId: target.id }, replace: true });
    }
  },
  component: VehiclePage,
});

function VehiclePage() {
  const { vehicleId } = Route.useParams();
  return <VehicleDetailScreen vehicleId={vehicleId} />;
}
