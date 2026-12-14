import { createFileRoute } from '@tanstack/react-router';

import { VehicleDetailScreen } from '@/features/logistics/fleet/VehicleDetailScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Pojazd — szczegóły of the partner fleet. */
export const Route = createFileRoute('/transport/fleet/$vehicleId')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: VehiclePage,
});

function VehiclePage() {
  const { vehicleId } = Route.useParams();
  return <VehicleDetailScreen vehicleId={vehicleId} />;
}
