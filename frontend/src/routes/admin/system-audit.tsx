import { createFileRoute, redirect } from '@tanstack/react-router';

/** Superseded by SCR-725 Dziennik audytu (`/admin/audit`, vault 82) — the old URL redirects there. */
export const Route = createFileRoute('/admin/system-audit')({
  beforeLoad: () => {
    throw redirect({ to: '/admin/audit', search: {}, replace: true });
  },
});
