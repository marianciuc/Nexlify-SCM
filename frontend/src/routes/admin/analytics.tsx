import { createFileRoute, useNavigate } from '@tanstack/react-router';

import { ANALYTICS_PERIODS } from '@/api/platform/admin-ops-queries';
import { AnalyticsScreen } from '@/features/platform/analytics/AnalyticsScreen';

interface AnalyticsSearch {
  period?: string;
}

/** SCR-726 Analityka platformy — `/admin/analytics`, roles ADM FIN (vault 82); `?period=YYYY-MM` (SCR-726.01). */
export const Route = createFileRoute('/admin/analytics')({
  validateSearch: (search: Record<string, unknown>): AnalyticsSearch =>
    typeof search.period === 'string' && /^\d{4}-\d{2}$/.test(search.period) ? { period: search.period } : {},
  component: AnalyticsPage,
  staticData: { crumb: { label: 'admin.nav.analyticsCrumb' } },
});

function AnalyticsPage() {
  const search = Route.useSearch();
  const navigate = useNavigate({ from: Route.fullPath });
  const period = search.period ?? ANALYTICS_PERIODS[0];
  return (
    <AnalyticsScreen
      period={period}
      onPeriodChange={(p) => void navigate({ search: (prev) => ({ ...prev, period: p === ANALYTICS_PERIODS[0] ? undefined : p }), replace: true })}
    />
  );
}
