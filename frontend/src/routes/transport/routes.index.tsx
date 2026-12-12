import { createFileRoute } from '@tanstack/react-router';

import { TripsListScreen } from '@/features/logistics/trips/TripsListScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Kursy of the partner fleet. */
export const Route = createFileRoute('/transport/routes/')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: TripsListScreen,
});
