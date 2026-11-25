import { createFileRoute } from '@tanstack/react-router';

import { PlanningSettingsScreen } from '@/features/logistics/settings/PlanningSettingsScreen';

/** SCR-418 Ustawienia planowania (read only). */
export const Route = createFileRoute('/logistics/settings')({
  component: PlanningSettingsScreen,
  staticData: { crumb: { label: 'logistics.planSettings.title' } },
});
