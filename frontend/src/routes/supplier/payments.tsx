import { createFileRoute } from '@tanstack/react-router';

import { SellerPaymentsScreen } from '@/features/supplier/payments/SellerPaymentsScreen';

/** WS-8 Płatności sprzedawcy: Stripe Connect onboarding; `?refresh=1` after returning from Stripe. */
export const Route = createFileRoute('/supplier/payments')({
  validateSearch: (search: Record<string, unknown>): { refresh?: string } => (search.refresh ? { refresh: String(search.refresh) } : {}),
  component: RouteComponent,
  staticData: { crumb: { label: 'supplier.sales.payments.title' } },
});

function RouteComponent() {
  const { refresh } = Route.useSearch();
  return <SellerPaymentsScreen refreshOnOpen={Boolean(refresh)} />;
}
