import { createFileRoute } from '@tanstack/react-router';

import { parseStockHealthSearch, type StockHealthSearch } from '@/features/analysis/stock-health/stock-health-search';
import { StockHealthScreen } from '@/features/analysis/stock-health/StockHealthScreen';

/** SCR-A03 Zapasy martwe i wiek zapasu — the status filter and the dead-stock threshold live in the URL. */
export const Route = createFileRoute('/supplier/inventory/analysis/stock-health')({
  validateSearch: (search: Record<string, unknown>): StockHealthSearch => parseStockHealthSearch(search),
  component: StockHealthRoute,
});

function StockHealthRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <StockHealthScreen search={search} onSearchChange={(next) => void navigate({ search: next, replace: true })} />;
}
