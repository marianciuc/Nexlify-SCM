import { createFileRoute } from '@tanstack/react-router';

import { PodScreen } from '@/features/driver/pod/PodScreen';

/** SCR-505 Potwierdzenie doręczenia (+ DLG-504 via ?dialog=DLG-504). */
export const Route = createFileRoute('/driver/stops/$stopId/pod')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: DriverPodPage,
  staticData: { crumb: { label: 'pod' } },
});

function DriverPodPage() {
  const { stopId } = Route.useParams();
  return <PodScreen stopId={stopId} />;
}

export default DriverPodPage;
