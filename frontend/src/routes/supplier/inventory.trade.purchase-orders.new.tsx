import { createFileRoute } from '@tanstack/react-router';

import { NEW_PURCHASE_ORDER, PurchaseOrderScreen } from '@/features/trade/purchase/PurchaseOrderScreen';

/** SCR-T09 Nowe zamówienie do dostawcy. */
export const Route = createFileRoute('/supplier/inventory/trade/purchase-orders/new')({
  component: () => <PurchaseOrderScreen orderId={NEW_PURCHASE_ORDER} />,
  staticData: { crumb: { label: 'trade.purchase.crumbs.new' } },
});
