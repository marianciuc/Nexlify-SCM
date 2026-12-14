import { createFileRoute } from '@tanstack/react-router';

import { CartScreen } from '@/features/buyer/cart/CartScreen';

/** SCR-104 Koszyk (BUY, OWN). */
export const Route = createFileRoute('/buyer/cart')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string } =>
    typeof search.scenario === 'string' ? { scenario: search.scenario } : {},
  component: CartScreen,
  staticData: { crumb: { label: 'buyer.menu.cart' } },
});
