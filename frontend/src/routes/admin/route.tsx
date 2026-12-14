import { createFileRoute } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/admin')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('platform', location),
  component: AdminRouteLayout,
  staticData: { crumb: { label: 'admin' } },
});

function AdminRouteLayout() {
  return <WorkspaceLayout workspace="platform" bannerAriaLabel="Panel platformy (Platforma)" />;
}

export default AdminRouteLayout;
