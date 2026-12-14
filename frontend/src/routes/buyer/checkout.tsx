import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Checkout section: SCR-105 (index) and SCR-106 (`/done`). */
export const Route = createFileRoute('/buyer/checkout')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string } =>
    typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {},
  component: Outlet,
  staticData: { crumb: { label: 'buyer.menu.cart' } },
});
