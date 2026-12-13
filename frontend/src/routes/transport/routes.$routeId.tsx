import { createFileRoute } from '@tanstack/react-router';

import { TripDetailScreen } from '@/features/logistics/trips/TripDetailScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Kurs — szczegóły of the partner fleet. */
export const Route = createFileRoute('/transport/routes/$routeId')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: TripPage,
});

function TripPage() {
  const { routeId } = Route.useParams();
  return <TripDetailScreen tripId={routeId} />;
}
