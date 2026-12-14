import { createFileRoute } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/buyer')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('buyer', location),
  component: BuyerRouteLayout,
  staticData: { crumb: { label: 'buyer' } },
});

function BuyerRouteLayout() {
  return <WorkspaceLayout workspace="buyer" bannerAriaLabel="Panel zakupów (Zakupy)" />;
}

export default BuyerRouteLayout;
