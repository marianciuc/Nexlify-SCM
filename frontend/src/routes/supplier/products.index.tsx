import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy product list (no Figma counterpart in vault 82) — superseded by SCR-202 Oferty. */
export const Route = createFileRoute('/supplier/products/')({
  beforeLoad: () => {
    throw redirect({ to: '/supplier/offers', search: {}, replace: true });
  },
});
