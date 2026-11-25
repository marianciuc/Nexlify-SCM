import { createFileRoute } from '@tanstack/react-router';

import { ExportsScreen } from '@/features/company/integrations/ExportsScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-812 Eksporty (OWN, CFN). */
export const Route = createFileRoute('/company/integrations/exports')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.exports' } },
});

function RouteComponent() {
  return <ExportsScreen />;
}
