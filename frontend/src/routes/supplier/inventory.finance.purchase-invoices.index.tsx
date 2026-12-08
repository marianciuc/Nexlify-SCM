import { createFileRoute } from '@tanstack/react-router';

import { parsePurchaseSearch, type PurchaseSearch } from '@/features/settlements/purchase/purchase-search';
import { PurchaseInvoicesScreen } from '@/features/settlements/purchase/PurchaseInvoicesScreen';

/** SCR-F07 Faktury zakupu — the filters and page live in the URL. */
export const Route = createFileRoute('/supplier/inventory/finance/purchase-invoices/')({
  validateSearch: (search: Record<string, unknown>): PurchaseSearch => parsePurchaseSearch(search),
  component: PurchaseInvoicesRoute,
});

function PurchaseInvoicesRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <PurchaseInvoicesScreen search={search} onSearchChange={next => void navigate({ search: next, replace: true })} />;
}
