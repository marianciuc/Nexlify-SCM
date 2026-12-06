import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

import { useMarketEnabled } from '@/api/company';
import { SalesOrdersScreen } from '@/features/supplier/orders/SalesOrdersScreen';
import { FULFILLMENT_TABS, type FulfillmentTab } from '@/features/warehouse/fulfillment/fulfillment-model';
import { FulfillmentQueueScreen } from '@/features/warehouse/fulfillment/FulfillmentQueueScreen';
import { StateFrame } from '@/patterns';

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

/**
 * SCR-316 Do realizacji. Fulfilment of marketplace orders: a company without the MARKET module (WS-0, warehouse
 * only) has none, so the screen says so instead of an always-empty queue (its menu entry is hidden too).
 */
function FulfillmentView() {
  const { t } = useTranslation();
  const { tab = 'toPick' } = Route.useSearch();
  const navigate = useNavigate({ from: Route.fullPath });
  const marketEnabled = useMarketEnabled();
  if (!marketEnabled) {
    return (
      <StateFrame
        type='noPermission'
        title={t('warehouse.fulfillment.marketOff.title')}
        description={t('warehouse.fulfillment.marketOff.text')}
        onBack={() => void navigate({ to: '/workspace' })}
      />
    );
  }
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