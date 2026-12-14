import { createFileRoute } from '@tanstack/react-router';

import { parseCompanySearch } from '@/features/company/search';
import { VerificationScreen } from '@/features/company/verification/VerificationScreen';

/** SCR-803 Weryfikacja firmy (OWN) + DLG-802, DLG-803. */
export const Route = createFileRoute('/company/verification')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <VerificationScreen />;
}
