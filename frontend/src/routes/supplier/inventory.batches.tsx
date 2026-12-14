import { createFileRoute, Outlet } from '@tanstack/react-router';

export const Route = createFileRoute('/supplier/inventory/batches')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.batches.crumb' } },
});
