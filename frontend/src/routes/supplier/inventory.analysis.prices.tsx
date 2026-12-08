import { createFileRoute } from '@tanstack/react-router';

import { AnalysisPendingScreen } from '@/features/analysis/AnalysisPendingScreen';

/** SCR-A04 Ceny zakupu i koszty. */
export const Route = createFileRoute('/supplier/inventory/analysis/prices')({
  component: () => <AnalysisPendingScreen screen='prices' />,
});
