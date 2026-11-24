import { createFileRoute } from '@tanstack/react-router';

import { requireWorkspaceAccess } from '@/lib/workspace-routing';
import { MobileShell } from '@/patterns/MobileShell';

/** Kierowca — mobile 390 shell (PAT-08) instead of the desktop sidebar shell. */
export const Route = createFileRoute('/driver')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('driver', location),
  component: DriverRouteLayout,
  staticData: { crumb: { label: 'driver' } },
});

function DriverRouteLayout() {
  return <MobileShell />;
}

export default DriverRouteLayout;
