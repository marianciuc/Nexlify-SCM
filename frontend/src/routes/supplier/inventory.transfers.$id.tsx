import { createFileRoute } from '@tanstack/react-router';

import { TransferDetailScreen } from '@/features/warehouse/transfers/TransferDetailScreen';

/** SCR-314 Przesunięcie — szczegóły. */
export const Route = createFileRoute('/supplier/inventory/transfers/$id')({
  component: TransferRoute,
});

function TransferRoute() {
  const { id } = Route.useParams();
  return <TransferDetailScreen transferId={id} />;
}
