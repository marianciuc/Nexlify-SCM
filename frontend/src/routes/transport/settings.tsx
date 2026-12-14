import { createFileRoute } from '@tanstack/react-router';

import { PlanningSettingsScreen } from '@/features/logistics/settings/PlanningSettingsScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/** Ustawienia of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/settings')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  component: PlanningSettingsScreen,
  staticData: { crumb: { label: 'logistics.planSettings.title' } },
});
