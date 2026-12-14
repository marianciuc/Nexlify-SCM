import { createFileRoute, redirect } from '@tanstack/react-router';

/** `/admin/risk` = the "Ryzyko" menu section; its landing screen is SCR-605. */
export const Route = createFileRoute('/admin/risk/')({
  beforeLoad: () => {
    throw redirect({ to: '/admin/risk/reviews', replace: true });
  },
});
