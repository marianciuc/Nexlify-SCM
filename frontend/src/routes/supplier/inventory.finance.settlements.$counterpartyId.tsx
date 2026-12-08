import { createFileRoute } from '@tanstack/react-router';

import { CounterpartySettlementScreen } from '@/features/settlements/settlements/CounterpartySettlementScreen';

/** SCR-F06 Rozrachunki — kontrahent. */
export const Route = createFileRoute('/supplier/inventory/finance/settlements/$counterpartyId')({
  component: CounterpartySettlementRoute,
});

function CounterpartySettlementRoute() {
  const { counterpartyId } = Route.useParams();
  return <CounterpartySettlementScreen counterpartyId={counterpartyId} />;
}
