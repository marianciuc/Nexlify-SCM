import { createFileRoute } from '@tanstack/react-router';

import { RatesScreen } from '@/features/finance/rates/RatesScreen';

/** SCR-603 Stawki prowizji — `/admin/finance/rates`, role FIN (vault 82) + DLG-601 (`?dialog=DLG-601`). */
export const Route = createFileRoute('/admin/finance/rates')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: RatesScreen,
  staticData: { crumb: { label: 'finance.nav.ratesCrumb' } },
});
