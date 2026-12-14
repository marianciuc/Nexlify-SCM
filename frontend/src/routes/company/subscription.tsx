import { createFileRoute, useNavigate } from '@tanstack/react-router';

import { SubscriptionScreen } from '@/features/company/subscription/SubscriptionScreen';

/** SCR-813 Plan i moduły (OWN changes, CFN reads). `?checkout=<id>` shows the status of a plan payment (WS-8). */
export const Route = createFileRoute('/company/subscription')({
  validateSearch: (search: Record<string, unknown>): { checkout?: string } =>
    typeof search.checkout === 'string' && search.checkout ? { checkout: search.checkout } : {},
  component: RouteComponent,
});

function RouteComponent() {
  const { checkout } = Route.useSearch();
  const navigate = useNavigate({ from: '/company/subscription' });
  return (
    <SubscriptionScreen
      checkoutId={checkout}
      onCheckoutChange={(id) => void navigate({ search: id ? { checkout: id } : {}, replace: !id })}
    />
  );
}
