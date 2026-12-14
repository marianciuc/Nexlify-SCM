import { createFileRoute } from '@tanstack/react-router';

import { MarkupRulesScreen } from '@/features/supplier/pricing/MarkupRulesScreen';

type MarkupSearch = { dialog?: string };

/** SCR-205 Reguły narzutu (SAL, OWN); DLG-205 via `?dialog=DLG-205`. */
export const Route = createFileRoute('/supplier/pricing/markup')({
  validateSearch: (search: Record<string, unknown>): MarkupSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: MarkupRulesScreen,
  staticData: { crumb: { label: 'supplier.sales.crumbs.markup' } },
});
