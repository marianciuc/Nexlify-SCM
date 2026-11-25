import { createFileRoute } from '@tanstack/react-router';

import { BuyerFinanceScreen } from '@/features/buyer/finance/BuyerFinanceScreen';

/** SCR-125 Finanse (zakupy) (CFN, OWN). `?scenario=tierD` shows S1 in fixture mode. */
export const Route = createFileRoute('/buyer/finance')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: BuyerFinanceScreen,
  staticData: { crumb: { label: 'buyer.menu.finance' } },
});
