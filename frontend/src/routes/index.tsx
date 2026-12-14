import { createFileRoute } from '@tanstack/react-router';

import { LandingPage } from '@/features/shell/landing/LandingPage';

/** SCR-001 Strona startowa (PUBLIC). Signed-in users get "Przejdź do przestrzeni" instead of sign-in. */
export const Route = createFileRoute('/')({ component: LandingPage });
