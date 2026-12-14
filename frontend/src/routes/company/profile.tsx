import { createFileRoute } from '@tanstack/react-router';

import { ProfileScreen } from '@/features/company/profile/ProfileScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-802 Profil firmy (OWN, CFN) + DLG-801. */
export const Route = createFileRoute('/company/profile')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <ProfileScreen />;
}
