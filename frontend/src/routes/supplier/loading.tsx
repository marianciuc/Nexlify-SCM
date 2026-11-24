import { createFileRoute, Outlet } from '@tanstack/react-router';

export const Route = createFileRoute('/supplier/loading')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.crumbs.loading' } },
});
