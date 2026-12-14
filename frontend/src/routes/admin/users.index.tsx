import { createFileRoute, redirect } from '@tanstack/react-router';

/** Superseded by SCR-721 Firmy (`/admin/companies`, vault 82) — the old URL redirects there. */
export const Route = createFileRoute('/admin/users/')({
  beforeLoad: () => {
    throw redirect({ to: '/admin/companies', search: {}, replace: true });
  },
});
