import { createFileRoute } from '@tanstack/react-router';

import { FleetScreen } from '@/features/logistics/fleet/FleetScreen';

/** SCR-408 Flota (+ DLG-406 via ?dialog=DLG-406). */
export const Route = createFileRoute('/logistics/fleet/')({
  component: FleetScreen,
});
