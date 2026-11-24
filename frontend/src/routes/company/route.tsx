import { createFileRoute } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

export const Route = createFileRoute('/company')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('company', location),
  component: CompanyRouteLayout,
  staticData: { crumb: { label: 'company' } },
});

function CompanyRouteLayout() {
  return <WorkspaceLayout workspace="company" bannerAriaLabel="Panel firmy (Firma)" />;
}

export default CompanyRouteLayout;
