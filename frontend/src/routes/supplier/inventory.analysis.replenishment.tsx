import { createFileRoute } from '@tanstack/react-router';

import { AnalysisPendingScreen } from '@/features/analysis/AnalysisPendingScreen';

/** SCR-A01 Uzupełnianie i prognoza. */
export const Route = createFileRoute('/supplier/inventory/analysis/replenishment')({
  component: () => <AnalysisPendingScreen screen='replenishment' />,
});
