import { createFileRoute } from '@tanstack/react-router';

import { RunResultScreen } from '@/features/logistics/run/RunResultScreen';

interface RunSearch {
  /** DRW-401 Rejs — szczegóły for this trip. */
  trip?: string;
  /** 84 SCR-403.05: map ↔ table. */
  view?: 'table';
  dialog?: string;
}

/** SCR-403 Wynik planowania (+ DRW-401 ?trip=, DLG-402/403/405 ?dialog=). */
export const Route = createFileRoute('/logistics/planner/runs/$runId')({
  validateSearch: (search: Record<string, unknown>): RunSearch => ({
    ...(typeof search.trip === 'string' ? { trip: search.trip } : {}),
    ...(search.view === 'table' ? { view: 'table' as const } : {}),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: RunPage,
});

function RunPage() {
  const { runId } = Route.useParams();
  const { trip, view } = Route.useSearch();
  const navigate = Route.useNavigate();
  return (
    <RunResultScreen
      runId={runId}
      tripId={trip ?? null}
      onTripChange={next =>
        void navigate({
          search: prev => {
            const rest = { ...prev };
            delete rest.trip;
            delete rest.dialog;
            return next ? { ...rest, trip: next } : rest;
          },
          replace: next === null,
          resetScroll: false,
        })
      }
      view={view ?? 'map'}
      onViewChange={next =>
        void navigate({
          search: prev => {
            const rest = { ...prev };
            delete rest.view;
            return next === 'table' ? { ...rest, view: 'table' as const } : rest;
          },
          replace: true,
          resetScroll: false,
        })
      }
    />
  );
}
