import { createFileRoute } from '@tanstack/react-router';

import { AbcXyzScreen } from '@/features/supplier/analytics/AbcXyzScreen';

/** SCR-224 Analiza ABC/XYZ (SAL, OWN, WSV) — Sprzedaż workspace (82); E1 via `?scenario=empty`. */
export const Route = createFileRoute('/supplier/inventory/abc-xyz')({
  component: AbcXyzScreen,
  staticData: { crumb: { label: 'supplier.sales.reports.abc' } },
});
