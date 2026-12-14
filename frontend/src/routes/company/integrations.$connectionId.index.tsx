import { createFileRoute } from '@tanstack/react-router';

import { ConnectionScreen } from '@/features/company/integrations/ConnectionScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-807 Połączenie — szczegóły (OWN). */
export const Route = createFileRoute('/company/integrations/$connectionId/')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.connection' } },
});

function RouteComponent() {
  const { connectionId } = Route.useParams();
  return <ConnectionScreen connectionId={connectionId} />;
}
