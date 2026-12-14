import { createFileRoute } from '@tanstack/react-router';

import { RefundsScreen } from '@/features/finance/refunds/RefundsScreen';

/** SCR-608 Zwroty ręczne — `/admin/finance/refunds`, role FIN (vault 82); DLG-011 confirmation. */
export const Route = createFileRoute('/admin/finance/refunds')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: RefundsScreen,
  staticData: { crumb: { label: 'finance.nav.refundsCrumb' } },
});
