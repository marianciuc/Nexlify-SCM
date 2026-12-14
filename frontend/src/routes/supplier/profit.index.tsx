import { createFileRoute, useNavigate } from '@tanstack/react-router';

import type { ProfitPeriod } from '@/api/analytics/seller-types';
import { ProfitScreen } from '@/features/supplier/profit/ProfitScreen';

type ProfitSearch = { period?: ProfitPeriod };
const PERIODS: ProfitPeriod[] = ['30d', '90d', 'month'];

/** SCR-222 Rentowność (SAL, OWN, CFN); `?period=30d|90d|month` (SCR-222.01). */
export const Route = createFileRoute('/supplier/profit/')({
  validateSearch: (search: Record<string, unknown>): ProfitSearch =>
    PERIODS.includes(search.period as ProfitPeriod) ? { period: search.period as ProfitPeriod } : {},
  component: ProfitRoute,
});

function ProfitRoute() {
  const { period = '30d' } = Route.useSearch();
  const navigate = useNavigate({ from: Route.fullPath });
  return <ProfitScreen period={period} onPeriodChange={(next) => void navigate({ search: next === '30d' ? {} : { period: next }, replace: true })} />;
}
