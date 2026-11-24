import { createFileRoute } from '@tanstack/react-router';

import { PLANNING_DEFAULT_DATE } from '@/api/logistics';
import { PlannerScreen } from '@/features/logistics/planner/PlannerScreen';

interface PlannerSearch {
  date?: string;
  dialog?: string;
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** SCR-402 Planowanie tras (+ DLG-401 via ?dialog=DLG-401). */
export const Route = createFileRoute('/logistics/planner/')({
  validateSearch: (search: Record<string, unknown>): PlannerSearch => ({
    ...(typeof search.date === 'string' && ISO_DATE.test(search.date) ? { date: search.date } : {}),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: PlannerPage,
});

function PlannerPage() {
  const { date = PLANNING_DEFAULT_DATE } = Route.useSearch();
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
