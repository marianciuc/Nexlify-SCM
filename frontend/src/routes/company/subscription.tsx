import { createFileRoute } from '@tanstack/react-router';

import { SubscriptionScreen } from '@/features/company/subscription/SubscriptionScreen';

/** SCR-813 Plan i moduły (OWN changes, CFN reads). */
export const Route = createFileRoute('/company/subscription')({
  component: RouteComponent,
});

function RouteComponent() {
  return <SubscriptionScreen />;
}
