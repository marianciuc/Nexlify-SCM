import { createFileRoute } from '@tanstack/react-router';

import { CompanyDetailScreen } from '@/features/platform/companies/CompanyDetailScreen';

/** SCR-722 Firma — szczegóły — `/admin/companies/$companyId`, roles MOD ADM VER FIN (vault 82) + DLG-714 (`?dialog=DLG-714`). */
export const Route = createFileRoute('/admin/companies/$companyId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: CompanyPage,
  staticData: { crumb: { label: 'admin.nav.companiesCrumb' } },
});

function CompanyPage() {
  const { companyId } = Route.useParams();
  return <CompanyDetailScreen companyId={companyId} />;
}
