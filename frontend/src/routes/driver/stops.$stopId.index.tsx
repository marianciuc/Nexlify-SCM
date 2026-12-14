import { createFileRoute } from '@tanstack/react-router';

import { StopScreen } from '@/features/driver/stop/StopScreen';

interface StopSearch {
  /** 82: `?type=pickup` → SCR-502, `?type=delivery` → SCR-504 (the stop itself decides; kept for links). */
  type?: 'pickup' | 'delivery';
  /** DLG-502 / DLG-503 / DLG-505 / DLG-506. */
  dialog?: string;
}

/** SCR-502 Odbiór u sprzedawcy · SCR-504 Dostawa do odbiorcy. */
export const Route = createFileRoute('/driver/stops/$stopId/')({
  validateSearch: (search: Record<string, unknown>): StopSearch => ({
    ...(search.type === 'pickup' || search.type === 'delivery' ? { type: search.type } : {}),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: DriverStopPage,
  staticData: { crumb: { label: 'stop' } },
});

function DriverStopPage() {
  const { stopId } = Route.useParams();
  return <StopScreen stopId={stopId} />;
}

export default DriverStopPage;
