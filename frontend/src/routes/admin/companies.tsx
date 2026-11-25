import { createFileRoute, Outlet } from '@tanstack/react-router';

/** "Firmy" section (SCR-721 / SCR-722) — gives SCR-722 its "Platforma › Firmy › rekord" breadcrumb. */
export const Route = createFileRoute('/admin/companies')({
  component: Outlet,
  staticData: { crumb: { label: 'admin.nav.companiesCrumb' } },
});
