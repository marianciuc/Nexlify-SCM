import { createFileRoute } from '@tanstack/react-router';

import { PurchaseOrdersScreen } from '@/features/trade/purchase/PurchaseOrdersScreen';

/** SCR-T08 Zamówienia do dostawców. */
export const Route = createFileRoute('/supplier/inventory/trade/purchase-orders/')({
  component: PurchaseOrdersScreen,
});
