import { createFileRoute } from '@tanstack/react-router';

import { PaymentScreen } from '@/features/settlements/payments/PaymentScreen';

/** SCR-F04 Płatność — karta. Addressed by id: the number contains slashes. */
export const Route = createFileRoute('/supplier/inventory/finance/payments/$id')({
  component: PaymentRoute,
});

function PaymentRoute() {
  const { id } = Route.useParams();
  return <PaymentScreen paymentId={id} />;
}
