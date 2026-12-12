import { createFileRoute } from '@tanstack/react-router';

import { HistoryScreen, validateHistorySearch } from '@/features/transport/history/HistoryScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Historia zmian of the partner fleet (spec 5.16). */
export const Route = createFileRoute('/transport/history')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  validateSearch: validateHistorySearch,
  component: HistoryScreen,
  staticData: { crumb: { label: 'transport.history.title' } },
});
