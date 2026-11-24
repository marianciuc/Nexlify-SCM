import { createFileRoute, useRouter } from '@tanstack/react-router';
import * as React from 'react';

import { requireWorkspaceAccess } from '@/lib/workspace-routing';
import { MobileShell } from '@/patterns/MobileShell';

/** Kierowca — mobile 390 shell (PAT-08) instead of the desktop sidebar shell. */
export const Route = createFileRoute('/driver')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('driver', location),
  component: DriverRouteLayout,
  staticData: { crumb: { label: 'driver' } },
});

/**
 * The driver app must keep working without network (82 SCR-501 S): load every driver screen's code-split
 * chunk while online, so navigating offline never hits a missing chunk.
 */
function usePreloadDriverScreens() {
  const router = useRouter();
  React.useEffect(() => {
    const id = window.setTimeout(() => {
      const preload = (p: Promise<unknown>) => void p.catch(() => undefined);
      preload(router.preloadRoute({ to: '/driver/today' }));
      preload(router.preloadRoute({ to: '/driver/map' }));
      preload(router.preloadRoute({ to: '/driver/finish' }));
      preload(router.preloadRoute({ to: '/driver/documents' }));
      const params = { stopId: '_' };
      preload(router.preloadRoute({ to: '/driver/stops/$stopId', params }));
      preload(router.preloadRoute({ to: '/driver/stops/$stopId/scan', params }));
      preload(router.preloadRoute({ to: '/driver/stops/$stopId/pod', params }));
    }, 300);
    return () => window.clearTimeout(id);
  }, [router]);
}

function DriverRouteLayout() {
  usePreloadDriverScreens();
  return <MobileShell />;
}

export default DriverRouteLayout;
