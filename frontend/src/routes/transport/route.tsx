import { createFileRoute } from '@tanstack/react-router';

import { CarrierWorkspaceLayout } from '@/features/transport/CarrierWorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/transport')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: TransportRouteLayout,
});

function TransportRouteLayout() {
  return <CarrierWorkspaceLayout workspace='transport' fallbackLabel='Transport własny (Transport)' />;
}

export default TransportRouteLayout;
