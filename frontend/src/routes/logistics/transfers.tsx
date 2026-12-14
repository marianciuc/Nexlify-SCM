import { createFileRoute } from '@tanstack/react-router';

import { TransfersScreen } from '@/features/logistics/transfers/TransfersScreen';

/** SCR-414 Przesunięcia w puli. */
export const Route = createFileRoute('/logistics/transfers')({
  component: TransfersScreen,
  staticData: { crumb: { label: 'logistics.transfers.title' } },
});
