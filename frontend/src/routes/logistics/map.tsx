import { createFileRoute } from '@tanstack/react-router';

import { LiveMapScreen } from '@/features/logistics/live/LiveMapScreen';

/** SCR-407 Mapa na żywo. */
export const Route = createFileRoute('/logistics/map')({
  component: LiveMapScreen,
  staticData: { crumb: { label: 'logistics.live.title' } },
});
