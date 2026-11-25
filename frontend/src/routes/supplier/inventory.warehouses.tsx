import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy URL of SCR-301 Magazyny — vault 82 puts it at `/supplier/inventory/map` (search such as `?dialog=` is kept). */
export const Route = createFileRoute('/supplier/inventory/warehouses')({
  beforeLoad: ({ search }) => {
    throw redirect({ to: '/supplier/inventory/map', search: search as never, replace: true });
  },
});
