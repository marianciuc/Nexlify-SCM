import { createFileRoute } from '@tanstack/react-router';

import { RunResultScreen } from '@/features/logistics/run/RunResultScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

interface RunSearch {
  trip?: string;
  view?: 'table';
  dialog?: string;
}

/** Wynik planowania of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/planner/runs/$runId')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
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
