import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy SKU page (no Figma counterpart in vault 82) — superseded by SCR-202 Oferty. */
export const Route = createFileRoute('/supplier/products/$sku')({
  beforeLoad: () => {
    throw redirect({ to: '/supplier/offers', search: {}, replace: true });
  },
});
