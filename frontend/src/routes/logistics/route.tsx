import { createFileRoute } from '@tanstack/react-router';

import { CarrierWorkspaceLayout } from '@/features/transport/CarrierWorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/logistics')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('logistics', location),
  component: LogisticsRouteLayout,
  staticData: { crumb: { label: 'logistics' } },
});

function LogisticsRouteLayout() {
  return <CarrierWorkspaceLayout workspace='logistics' fallbackLabel='Panel logistyki platformy (Logistyka)' />;
}

export default LogisticsRouteLayout;
