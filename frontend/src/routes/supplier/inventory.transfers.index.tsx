import { createFileRoute } from '@tanstack/react-router';

import { TransfersListScreen } from '@/features/warehouse/transfers/TransfersListScreen';

/** SCR-313 Przesunięcia (+ DLG-310 via `?dialog=DLG-310`). */
export const Route = createFileRoute('/supplier/inventory/transfers/')({
  component: TransfersListScreen,
});
