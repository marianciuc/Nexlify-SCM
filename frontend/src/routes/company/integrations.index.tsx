import { createFileRoute } from '@tanstack/react-router';

import { IntegrationsScreen } from '@/features/company/integrations/IntegrationsScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-806 Integracje (OWN) + DLG-808, DLG-809, DLG-810. */
export const Route = createFileRoute('/company/integrations/')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
});

function RouteComponent() {
  return <IntegrationsScreen />;
}
