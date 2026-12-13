import { createFileRoute } from '@tanstack/react-router';

import { LiveMapScreen } from '@/features/logistics/live/LiveMapScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Mapa na żywo of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/map')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: LiveMapScreen,
  staticData: { crumb: { label: 'logistics.live.title' } },
});
