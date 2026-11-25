import { createFileRoute } from '@tanstack/react-router';

import { ForecastScreen } from '@/features/supplier/analytics/ForecastScreen';

/** SCR-225 Prognoza popytu (SAL, OWN, WSV) — planned feature placeholder; S1 via `?scenario=unavailable`. */
export const Route = createFileRoute('/supplier/inventory/forecast')({
  component: ForecastScreen,
  staticData: { crumb: { label: 'supplier.sales.reports.forecast' } },
});
