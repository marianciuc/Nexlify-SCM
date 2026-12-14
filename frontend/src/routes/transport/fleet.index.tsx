import { createFileRoute } from '@tanstack/react-router';

import { FleetScreen } from '@/features/logistics/fleet/FleetScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Flota of the partner fleet (+ DLG-406 via ?dialog=DLG-406). */
export const Route = createFileRoute('/transport/fleet/')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: FleetScreen,
});
