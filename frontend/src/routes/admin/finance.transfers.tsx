import { createFileRoute } from '@tanstack/react-router';

import { TransfersScreen } from '@/features/finance/transfers/TransfersScreen';

/** SCR-604 Płatności przelewem — `/admin/finance/transfers`, role FIN (vault 82); assign via `?dialog=DLG-214`. */
export const Route = createFileRoute('/admin/finance/transfers')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: TransfersScreen,
  staticData: { crumb: { label: 'finance.nav.transfersCrumb' } },
});
