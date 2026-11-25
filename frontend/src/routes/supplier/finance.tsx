import { createFileRoute } from '@tanstack/react-router';

import { SellerFinanceScreen } from '@/features/supplier/finance/SellerFinanceScreen';

type FinanceSearch = { dialog?: string };

/** SCR-226 Finanse sprzedawcy (CFN, OWN); DLG-214 via `?dialog=DLG-214`. */
export const Route = createFileRoute('/supplier/finance')({
  validateSearch: (search: Record<string, unknown>): FinanceSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: SellerFinanceScreen,
  staticData: { crumb: { label: 'supplier.sales.reports.finance' } },
});
