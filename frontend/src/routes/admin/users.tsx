import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Legacy "Organizacje" section — superseded by SCR-721 Firmy (`/admin/companies`); children redirect there. */
export const Route = createFileRoute('/admin/users')({
  component: Outlet,
});
