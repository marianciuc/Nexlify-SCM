import { createFileRoute } from '@tanstack/react-router';

import { CheckoutScreen } from '@/features/buyer/checkout/CheckoutScreen';

/** SCR-105 Zamówienie (checkout) (BUY, OWN). */
export const Route = createFileRoute('/buyer/checkout/')({
  component: CheckoutScreen,
  staticData: { crumb: { label: 'buyer.checkoutPage.crumb' } },
});
