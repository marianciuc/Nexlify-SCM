import { createFileRoute } from '@tanstack/react-router';

import { OrdersListScreen } from '@/features/buyer/orders/OrdersListScreen';

/** SCR-107 Zamówienia (BUY, OWN, CFN). `?scenario=empty` shows E1 in fixture mode. */
export const Route = createFileRoute('/buyer/orders/')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: OrdersListScreen,
});
