import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Sprzedaż i zakupy (WS-2): kontrahenci, zamówienia, cenniki, raporty — `/supplier/inventory/trade/…`. */
export const Route = createFileRoute('/supplier/inventory/trade')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.nav.trade' } },
});
