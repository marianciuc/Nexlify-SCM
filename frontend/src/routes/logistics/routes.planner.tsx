import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy URL of the route planner — SCR-402 lives at /logistics/planner. */
export const Route = createFileRoute('/logistics/routes/planner')({
  beforeLoad: () => {
    throw redirect({ to: '/logistics/planner', replace: true });
  },
});
