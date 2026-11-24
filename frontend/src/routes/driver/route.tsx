import { createFileRoute } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/driver')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('driver', location),
  component: DriverRouteLayout,
  staticData: { crumb: { label: 'driver' } },
});

function DriverRouteLayout() {
  return <WorkspaceLayout workspace="driver" bannerAriaLabel="Panel kierowcy (Kierowca)" />;
}

export default DriverRouteLayout;
