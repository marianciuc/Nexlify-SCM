import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Kurierzy (WS-7): courier parcels of a seller; the shell is Magazyn or Sprzedaż, whichever the user holds. */
export const Route = createFileRoute('/supplier/couriers')({
  component: Outlet,
  staticData: { crumb: { label: 'courier.nav.title' } },
});
