import { createFileRoute } from '@tanstack/react-router';

import { parsePaymentsSearch, type PaymentsSearch } from '@/features/settlements/payments/payments-search';
import { PaymentsScreen } from '@/features/settlements/payments/PaymentsScreen';

/** SCR-F03 Płatności — the payment journal; its filters and page live in the URL. */
export const Route = createFileRoute('/supplier/inventory/finance/payments/')({
  validateSearch: (search: Record<string, unknown>): PaymentsSearch => parsePaymentsSearch(search),
  component: PaymentsRoute,
});

function PaymentsRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <PaymentsScreen search={search} onSearchChange={next => void navigate({ search: next, replace: true })} />;
}
