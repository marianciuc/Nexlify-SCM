import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Towary section (SCR-320 list, SCR-321 card). */
export const Route = createFileRoute('/supplier/inventory/products')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.nav.products' } },
});
