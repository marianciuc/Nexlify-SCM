import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy "new product" form (no Figma counterpart in vault 82) — superseded by SCR-206 Nowy produkt (`?step=find`). */
export const Route = createFileRoute('/supplier/products/new')({
  beforeLoad: () => {
    throw redirect({ to: '/supplier/catalog/new', search: { step: 'find' }, replace: true });
  },
});
