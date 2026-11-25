import { createFileRoute } from '@tanstack/react-router';

import { RebalanceScreen } from '@/features/warehouse/rebalance/RebalanceScreen';

/** SCR-315 Rebalansowanie (+ DLG-311 / DLG-312 / DRW-301 via `?dialog=`). */
export const Route = createFileRoute('/supplier/inventory/rebalance')({
  component: RebalanceScreen,
  staticData: { crumb: { label: 'warehouse.rebalance.crumb' } },
});
