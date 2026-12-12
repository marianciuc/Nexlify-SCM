import { useSalesOrdersQuery, type SalesOrderStatus, type SalesOrderSummary } from '@/api/trade';

import { OrdersList } from '../orders/OrdersList';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

import { useDeliveryAvailable } from './DeliverySection';

const STATUSES: SalesOrderStatus[] = ['DRAFT', 'CONFIRMED', 'PARTIALLY_ISSUED', 'ISSUED', 'CLOSED', 'CANCELLED'];

/** The list query of the screen, as a hook the shared list can call. */
const useSalesRows = (params: { status: string; counterpartyId: string; page: number; size: number; deliveryStatus?: string }) =>
  useSalesOrdersQuery({ ...params, status: params.status as SalesOrderStatus | '' });

/** SCR-T06 Zamówienia klientów. */
export function SalesOrdersScreen() {
  const { canManageSales } = useTradeAccess();
  const showDelivery = useDeliveryAvailable();
  return (
    <OrdersList<SalesOrderSummary>
      scope='trade.sales'
      statuses={STATUSES}
      kind='CUSTOMER'
      canCreate={canManageSales}
      showInvoiceStatus
      showDelivery={showDelivery}
      expectedOf={row => row.dueDate}
      useRows={useSalesRows}
      openPath={TRADE_PATHS.salesOrder}
      newPath={TRADE_PATHS.salesOrder('new')}
    />
  );
}
