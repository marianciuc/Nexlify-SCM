import { createFileRoute } from '@tanstack/react-router';

import { BuyerDashboardScreen } from '@/features/buyer/dashboard/BuyerDashboardScreen';

/** SCR-101 Pulpit zakupów (BUY, OWN, CFN). `?scenario=empty|noData` shows E1 / S1 in fixture mode. */
export const Route = createFileRoute('/buyer/dashboard')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: BuyerDashboardScreen,
  staticData: { crumb: { label: 'buyer.menu.dashboard' } },
});
