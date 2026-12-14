import { createFileRoute, redirect } from '@tanstack/react-router';

import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** "New vehicle" opens DLG-406 over Flota (`?dialog=DLG-406`), as in `/logistics`. */
export const Route = createFileRoute('/transport/fleet/new')({
  beforeLoad: async ({ location }) => {
    await requireWorkspaceAccess('transport', location);
    throw redirect({ to: '/transport/fleet', search: { dialog: 'DLG-406' } as never, replace: true });
  },
});
