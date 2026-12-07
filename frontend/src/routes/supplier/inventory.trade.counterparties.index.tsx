import { createFileRoute } from '@tanstack/react-router';

import { CounterpartiesScreen } from '@/features/trade/counterparties/CounterpartiesScreen';

/** SCR-T01 Kontrahenci. */
export const Route = createFileRoute('/supplier/inventory/trade/counterparties/')({
  component: CounterpartiesScreen,
});
