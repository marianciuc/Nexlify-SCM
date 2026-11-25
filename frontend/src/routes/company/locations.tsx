import { createFileRoute } from '@tanstack/react-router';

import { LocationsScreen } from '@/features/company/locations/LocationsScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-805 Lokalizacje (OWN, BUY, WSV) + DLG-807. */
export const Route = createFileRoute('/company/locations')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <LocationsScreen />;
}
