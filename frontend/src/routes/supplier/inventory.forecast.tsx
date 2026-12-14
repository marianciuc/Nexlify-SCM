import { createFileRoute, redirect } from '@tanstack/react-router';

/** The SCR-225 stub is gone: the old address leads to SCR-A01, "Uzupełnianie i prognoza" (WS-5). */
export const Route = createFileRoute('/supplier/inventory/forecast')({
  beforeLoad: () => {
    throw redirect({ to: '/supplier/inventory/analysis/replenishment', replace: true });
  },
});
