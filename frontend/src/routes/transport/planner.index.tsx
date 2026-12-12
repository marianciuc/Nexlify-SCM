import { createFileRoute } from '@tanstack/react-router';

import { planningDefaultDate } from '@/api/logistics';
import { PlannerScreen } from '@/features/logistics/planner/PlannerScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

interface PlannerSearch {
  date?: string;
  dialog?: string;
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** Planowanie tras of the partner fleet: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/planner/')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  validateSearch: (search: Record<string, unknown>): PlannerSearch => ({
    ...(typeof search.date === 'string' && ISO_DATE.test(search.date) ? { date: search.date } : {}),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: PlannerPage,
});

function PlannerPage() {
  const { date = planningDefaultDate() } = Route.useSearch();
  const navigate = Route.useNavigate();
  return (
    <PlannerScreen
      date={date}
      onDateChange={next =>
        void navigate({ search: prev => ({ ...prev, date: next }), replace: true })
      }
    />
  );
}
