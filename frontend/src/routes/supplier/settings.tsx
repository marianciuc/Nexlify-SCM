import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy supplier settings (no Figma counterpart in vault 82) — company data lives in SCR-802 Profil firmy. */
export const Route = createFileRoute('/supplier/settings')({
  beforeLoad: () => {
    throw redirect({ to: '/company/profile', search: {}, replace: true });
  },
});
