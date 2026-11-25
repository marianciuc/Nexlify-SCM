import { createFileRoute, Outlet } from '@tanstack/react-router';

export const Route = createFileRoute('/supplier/inventory/transfers')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.transfers.crumb' } },
});
