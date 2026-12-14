import { createFileRoute } from '@tanstack/react-router';

import { ReportsScreen } from '@/features/logistics/reports/ReportsScreen';

/** SCR-401 Raporty logistyki. */
export const Route = createFileRoute('/logistics/reports')({
  component: ReportsScreen,
  staticData: { crumb: { label: 'logistics.reports.title' } },
});
