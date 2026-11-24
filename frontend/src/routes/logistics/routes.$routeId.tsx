import { createFileRoute, redirect } from '@tanstack/react-router';

import { TripDetailScreen } from '@/features/logistics/trips/TripDetailScreen';

/** Legacy demo ids (`rot-01`…) map to the kursy of run #1187. */
const LEGACY_ID = /^rot-0(\d)$/;

/** SCR-406 Kurs — szczegóły. */
export const Route = createFileRoute('/logistics/routes/$routeId')({
  beforeLoad: ({ params }) => {
    const legacy = LEGACY_ID.exec(params.routeId);
    if (legacy) {
      throw redirect({
        to: '/logistics/routes/$routeId',
        params: { routeId: `TR-${String(407 + Number(legacy[1])).padStart(4, '0')}` },
        replace: true,
      });
    }
  },
  component: TripPage,
});

function TripPage() {
  const { routeId } = Route.useParams();
  return <TripDetailScreen tripId={routeId} />;
}
