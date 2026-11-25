import { createFileRoute, useNavigate } from '@tanstack/react-router';

import { SalesOrdersScreen } from '@/features/supplier/orders/SalesOrdersScreen';
import { FULFILLMENT_TABS, type FulfillmentTab } from '@/features/warehouse/fulfillment/fulfillment-model';
import { FulfillmentQueueScreen } from '@/features/warehouse/fulfillment/FulfillmentQueueScreen';

export interface SupplierOrdersSearch {
  /** `fulfillment` = Magazyn SCR-316 Do realizacji; absent = Sprzedaż SCR-213 Zamówienia sprzedaży. */
  view?: 'fulfillment';
  /** SCR-316 tab. */
  tab?: FulfillmentTab;
  /** URL-addressable overlay (useUrlDialog). */
  dialog?: string;
}

export const Route = createFileRoute('/supplier/orders/')({
  validateSearch: (search: Record<string, unknown>): SupplierOrdersSearch => ({
    view: search.view === 'fulfillment' ? 'fulfillment' : undefined,
    tab: FULFILLMENT_TABS.includes(search.tab as FulfillmentTab) ? (search.tab as FulfillmentTab) : undefined,
    dialog: typeof search.dialog === 'string' ? search.dialog : undefined,
  }),
  component: SupplierOrdersRoute,
});

/** One URL, two workspaces (82 §2.4): `?view=fulfillment` renders the warehouse queue. */
function SupplierOrdersRoute() {
  const { view } = Route.useSearch();
  if (view === 'fulfillment') return <FulfillmentView />;
  return <SalesOrdersScreen />;
}

/** SCR-316 Do realizacji. */
function FulfillmentView() {
  const { tab = 'toPick' } = Route.useSearch();
  const navigate = useNavigate({ from: Route.fullPath });
  return (
    <FulfillmentQueueScreen
      tab={tab}
      onTabChange={(next) =>
        void navigate({ search: (prev) => ({ ...prev, tab: next === 'toPick' ? undefined : next }), replace: true })
      }
    />
  );
}

export default SupplierOrdersRoute;