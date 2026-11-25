import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy "new vehicle" page — vault 82 opens DLG-406 Pojazd over SCR-408 Flota (`?dialog=DLG-406`). */
export const Route = createFileRoute('/logistics/fleet/new')({
  beforeLoad: () => {
    throw redirect({ to: '/logistics/fleet', search: { dialog: 'DLG-406' } as never, replace: true });
  },
});
