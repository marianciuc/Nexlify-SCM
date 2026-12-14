import { createFileRoute } from '@tanstack/react-router';

import { RfqBoardScreen } from '@/features/supplier/bids/RfqBoardScreen';

/** SCR-217 Zapytania dla mnie (SAL, OWN). */
export const Route = createFileRoute('/supplier/bids/board/')({
  component: RfqBoardScreen,
  staticData: { crumb: { label: 'supplier.sales.crumbs.board' } },
});
