import { createFileRoute } from '@tanstack/react-router';

import { ContractsScreen } from '@/features/supplier/contracts/ContractsScreen';

type ContractsSearch = { dialog?: string };

/** SCR-215 Umowy cenowe (SAL, OWN); DLG-210 via `?dialog=DLG-210`. */
export const Route = createFileRoute('/supplier/pricing/contracts/')({
  validateSearch: (search: Record<string, unknown>): ContractsSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: ContractsScreen,
  staticData: { crumb: { label: 'supplier.sales.crumbs.contracts' } },
});
