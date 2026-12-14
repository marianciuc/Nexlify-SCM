import { createFileRoute } from '@tanstack/react-router';

import { parsePricesSearch, type PricesSearch } from '@/features/analysis/prices/prices-search';
import { PricesScreen } from '@/features/analysis/prices/PricesScreen';

/** SCR-A04 Ceny zakupu i koszty — tab, period, supplier and channel live in the URL. */
export const Route = createFileRoute('/supplier/inventory/analysis/prices')({
  validateSearch: (search: Record<string, unknown>): PricesSearch => parsePricesSearch(search),
  component: PricesRoute,
});

function PricesRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <PricesScreen search={search} onSearchChange={(next) => void navigate({ search: next, replace: true })} />;
}
