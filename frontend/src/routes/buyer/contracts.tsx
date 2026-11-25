import { createFileRoute } from '@tanstack/react-router';

import { PriceAgreementsScreen } from '@/features/buyer/contracts/PriceAgreementsScreen';

/** SCR-124 Umowy cenowe (BUY, OWN; read only). `?scenario=empty` shows E1 in fixture mode. */
export const Route = createFileRoute('/buyer/contracts')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: PriceAgreementsScreen,
  staticData: { crumb: { label: 'buyer.menu.contracts' } },
});
