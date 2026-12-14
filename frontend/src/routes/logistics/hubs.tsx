import { createFileRoute } from '@tanstack/react-router';

import { HubsScreen } from '@/features/logistics/hubs/HubsScreen';

/** SCR-417 Huby przeładunkowe (planned feature). */
export const Route = createFileRoute('/logistics/hubs')({
  component: HubsScreen,
  staticData: { crumb: { label: 'logistics.hubs.title' } },
});
