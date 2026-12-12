import { createFileRoute } from '@tanstack/react-router';

import { PoolScreen } from '@/features/logistics/pool/PoolScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Pula przesyłek of the partner fleet (own ORDER and DIRECT shipments): the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/pool')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: PoolScreen,
  staticData: { crumb: { label: 'logistics.pool.title' } },
});
