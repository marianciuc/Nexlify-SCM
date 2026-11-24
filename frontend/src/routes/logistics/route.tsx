import { createFileRoute } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/logistics')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('logistics', location),
  component: LogisticsRouteLayout,
  staticData: { crumb: { label: 'logistics' } },
});

function LogisticsRouteLayout() {
  return <WorkspaceLayout workspace="logistics" bannerAriaLabel="Panel logistyki platformy (Logistyka)" />;
}

export default LogisticsRouteLayout;
