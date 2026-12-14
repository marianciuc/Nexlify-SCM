import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy e-CMR list (no Figma counterpart in vault 82) — transport documents live in SCR-416 Dokumenty przewozowe. */
export const Route = createFileRoute('/logistics/ecmr')({
  beforeLoad: () => {
    throw redirect({ to: '/logistics/documents', search: {}, replace: true });
  },
});
