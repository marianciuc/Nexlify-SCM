import { createFileRoute } from '@tanstack/react-router';

import { ImportReportScreen } from '@/features/company/integrations/ImportReportScreen';
import { parseCompanySearch } from '@/features/company/search';

/** SCR-809 Raport importu (OWN, WSV) + DLG-811. */
export const Route = createFileRoute('/company/integrations/imports/$jobId')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.importReport' } },
});

function RouteComponent() {
  const { jobId } = Route.useParams();
  return <ImportReportScreen jobId={jobId} />;
}
