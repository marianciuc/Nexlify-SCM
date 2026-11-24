import { createFileRoute } from '@tanstack/react-router';

import { LoadingSlotScreen } from '@/features/warehouse/slot/LoadingSlotScreen';

/** SCR-319 Załadunek — slot (+ DLG-316 via `?dialog=DLG-316`). */
export const Route = createFileRoute('/supplier/loading/$slotId')({
  component: SlotRoute,
});

function SlotRoute() {
  const { slotId } = Route.useParams();
  return <LoadingSlotScreen slotId={slotId} />;
}
