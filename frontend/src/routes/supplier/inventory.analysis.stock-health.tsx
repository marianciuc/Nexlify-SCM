import { createFileRoute } from '@tanstack/react-router';

import { AnalysisPendingScreen } from '@/features/analysis/AnalysisPendingScreen';

/** SCR-A03 Zapasy martwe i wiek zapasu. */
export const Route = createFileRoute('/supplier/inventory/analysis/stock-health')({
  component: () => <AnalysisPendingScreen screen='stockHealth' />,
});
