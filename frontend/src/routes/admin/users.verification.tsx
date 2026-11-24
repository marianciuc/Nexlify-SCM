import { createFileRoute, redirect } from '@tanstack/react-router';

/** Superseded by SCR-711 (`/admin/verification`, vault 82) — the old URL redirects there. */
export const Route = createFileRoute('/admin/users/verification')({
  beforeLoad: () => {
    throw redirect({ to: '/admin/verification', search: {}, replace: true });
  },
});
