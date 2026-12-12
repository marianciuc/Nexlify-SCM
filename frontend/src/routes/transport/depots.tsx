import { createFileRoute } from '@tanstack/react-router';

import { DepotsScreen } from '@/features/logistics/depots/DepotsScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Bazy (depoty) of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/depots')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: DepotsScreen,
  staticData: { crumb: { label: 'logistics.fleetList.depotsLink' } },
});
