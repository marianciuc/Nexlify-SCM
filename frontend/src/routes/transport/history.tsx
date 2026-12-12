import { createFileRoute } from '@tanstack/react-router';

import { HistoryScreen } from '@/features/transport/HistoryScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Historia zmian of the partner fleet (spec 5.16). */
export const Route = createFileRoute('/transport/history')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: HistoryScreen,
  staticData: { crumb: { label: 'transport.history.title' } },
});
