import { createFileRoute } from '@tanstack/react-router';

import { OnboardingScreen } from '@/features/company/onboarding/OnboardingScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-801 Pierwsze kroki (OWN). */
export const Route = createFileRoute('/company/onboarding')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <OnboardingScreen />;
}
