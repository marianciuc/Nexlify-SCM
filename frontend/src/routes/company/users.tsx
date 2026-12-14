import { createFileRoute } from '@tanstack/react-router';

import { parseCompanySearch } from '@/features/company/search';
import { UsersScreen } from '@/features/company/users/UsersScreen';

/** SCR-804 Pracownicy (OWN) + DLG-804, DLG-805, DLG-806. */
export const Route = createFileRoute('/company/users')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <UsersScreen />;
}
