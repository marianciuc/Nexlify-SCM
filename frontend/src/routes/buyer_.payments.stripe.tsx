import { createFileRoute } from '@tanstack/react-router';

import { StripeCheckoutScreen } from '@/features/buyer/payment/StripeCheckoutScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/**
 * SCR-111 Stripe Checkout (test). Stands in for the external `checkout.stripe.com` page in fixture mode, so it
 * renders outside the buyer shell (no sidebar), like the Figma frame.
 */
export const Route = createFileRoute('/buyer_/payments/stripe')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('buyer', location),
  validateSearch: (search: Record<string, unknown>): { payment: string } => ({
    payment: typeof search.payment === 'string' ? search.payment : '',
  }),
  component: StripePage,
});

function StripePage() {
  const { payment } = Route.useSearch();
  return <StripeCheckoutScreen paymentId={payment} />;
}
