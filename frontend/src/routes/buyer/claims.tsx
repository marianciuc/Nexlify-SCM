import { createFileRoute, Outlet } from '@tanstack/react-router';

export const Route = createFileRoute('/buyer/claims')({
  component: Outlet,
  staticData: { crumb: { label: 'buyer.menu.claims' } },
});
