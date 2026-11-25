import { createFileRoute } from '@tanstack/react-router';

import { PlatformDashboardScreen } from '@/features/platform/dashboard/PlatformDashboardScreen';

/** SCR-700 Pulpit platformy — `/admin`, roles ADM VER CAT MOD FIN (vault 82, PF-13). */
export const Route = createFileRoute('/admin/')({
  component: PlatformDashboardScreen,
  staticData: { crumb: { label: 'admin.nav.dashboard' } },
});
