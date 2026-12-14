import { createFileRoute } from '@tanstack/react-router';

import { TripsListScreen } from '@/features/logistics/trips/TripsListScreen';

/** SCR-405 Kursy. */
export const Route = createFileRoute('/logistics/routes/')({
  component: TripsListScreen,
});
