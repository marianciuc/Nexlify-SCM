import { createFileRoute } from '@tanstack/react-router';

import { ReportsScreen } from '@/features/logistics/reports/ReportsScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Raporty of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/reports')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: ReportsScreen,
  staticData: { crumb: { label: 'logistics.reports.title' } },
});
