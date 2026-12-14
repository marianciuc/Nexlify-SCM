import { createFileRoute, useNavigate } from '@tanstack/react-router';

import { FINANCE_PERIODS, FinanceOverviewScreen } from '@/features/finance/overview/FinanceOverviewScreen';

interface FinanceSearch {
  period?: string;
}

/** SCR-601 Finanse platformy — `/admin/finance`, role FIN (vault 82). */
export const Route = createFileRoute('/admin/finance/')({
  validateSearch: (search: Record<string, unknown>): FinanceSearch =>
    typeof search.period === 'string' && /^\d{4}-\d{2}$/.test(search.period) ? { period: search.period } : {},
  component: FinanceOverviewPage,
  staticData: { crumb: { label: 'finance.nav.settlements' } },
});

function FinanceOverviewPage() {
  const navigate = useNavigate({ from: Route.fullPath });
  const { period = FINANCE_PERIODS[0] } = Route.useSearch();
  return (
    <FinanceOverviewScreen
      period={period}
      onPeriodChange={(next) => void navigate({ search: (prev) => ({ ...prev, period: next === FINANCE_PERIODS[0] ? undefined : next }), replace: true })}
    />
  );
}
