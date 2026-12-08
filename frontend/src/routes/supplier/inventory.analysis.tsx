import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Analiza (WS-5): uzupełnianie i prognoza, zapasy martwe, ceny zakupu — `/supplier/inventory/analysis/…`. */
export const Route = createFileRoute('/supplier/inventory/analysis')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.nav.analysis' } },
});
