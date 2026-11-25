import { createFileRoute } from '@tanstack/react-router';

import { MappingScreen } from '@/features/company/integrations/MappingScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-808 Mapowanie pól (OWN). */
export const Route = createFileRoute('/company/integrations/$connectionId/mapping')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.mapping' } },
});

function RouteComponent() {
  const { connectionId } = Route.useParams();
  return <MappingScreen connectionId={connectionId} />;
}
