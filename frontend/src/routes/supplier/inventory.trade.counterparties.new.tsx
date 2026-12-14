import { createFileRoute } from '@tanstack/react-router';

import { CounterpartyFormScreen } from '@/features/trade/counterparties/CounterpartyFormScreen';

/** SCR-T02 Kontrahent — nowy. */
export const Route = createFileRoute('/supplier/inventory/trade/counterparties/new')({
  component: () => <CounterpartyFormScreen />,
  staticData: { crumb: { label: 'trade.counterparties.crumbs.new' } },
});
