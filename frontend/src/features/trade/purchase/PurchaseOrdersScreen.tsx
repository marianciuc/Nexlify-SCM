import { usePurchaseOrdersQuery, type PurchaseOrderStatus, type PurchaseOrderSummary } from '@/api/trade';

import { OrdersList } from '../orders/OrdersList';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

const STATUSES: PurchaseOrderStatus[] = ['DRAFT', 'SENT', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CLOSED', 'CANCELLED'];

/** The list query of the screen, as a hook the shared list can call. */
const usePurchaseRows = (params: { status: string; counterpartyId: string; page: number; size: number }) =>
  usePurchaseOrdersQuery({ ...params, status: params.status as PurchaseOrderStatus | '' });

/** SCR-T08 Zamówienia do dostawców. */
export function PurchaseOrdersScreen() {
  const { canManagePurchases } = useTradeAccess();
  return (
    <OrdersList<PurchaseOrderSummary>
      scope='trade.purchase'
      statuses={STATUSES}
      kind='SUPPLIER'
      canCreate={canManagePurchases}
      expectedOf={row => row.expectedDate}
      useRows={usePurchaseRows}
      openPath={TRADE_PATHS.purchaseOrder}
      newPath={TRADE_PATHS.purchaseOrder('new')}
    />
  );
}
