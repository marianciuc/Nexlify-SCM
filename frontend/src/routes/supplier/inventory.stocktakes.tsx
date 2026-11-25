import { createFileRoute, Outlet } from '@tanstack/react-router';

export const Route = createFileRoute('/supplier/inventory/stocktakes')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.stocktake.crumb' } },
});
