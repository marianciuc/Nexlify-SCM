import { createFileRoute } from '@tanstack/react-router';

import { parseCompanySearch } from '@/features/company/search';
import { DeliveryLogScreen } from '@/features/company/webhooks/DeliveryLogScreen';

/** SCR-811 Log dostaw webhooków (OWN). */
export const Route = createFileRoute('/company/integrations/webhooks/$id/log')({
  validateSearch: parseCompanySearch,
  component: RouteComponent,
  staticData: { crumb: { label: 'company.crumbs.deliveryLog' } },
});

function RouteComponent() {
  const { id } = Route.useParams();
  return <DeliveryLogScreen webhookId={id} />;
}
