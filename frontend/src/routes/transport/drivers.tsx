import { createFileRoute } from '@tanstack/react-router';

import { DriversScreen } from '@/features/logistics/drivers/DriversScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Kierowcy of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/drivers')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: DriversScreen,
  staticData: { crumb: { label: 'logistics.driverList.title' } },
});
