import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Finanse (WS-4): kasa, płatności, rozrachunki, faktury zakupu — `/supplier/inventory/finance/…`. */
export const Route = createFileRoute('/supplier/inventory/finance')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.nav.finance' } },
});
