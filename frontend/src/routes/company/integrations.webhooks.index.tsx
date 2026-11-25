import { createFileRoute } from '@tanstack/react-router';

import { parseCompanySearch } from '@/features/company/search';
import { WebhooksScreen } from '@/features/company/webhooks/WebhooksScreen';

/** SCR-810 Webhooki (OWN) + DLG-812, DLG-813, DLG-814. */
export const Route = createFileRoute('/company/integrations/webhooks/')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.webhooks' } },
});

function RouteComponent() {
  return <WebhooksScreen />;
}
