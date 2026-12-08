import { createFileRoute } from '@tanstack/react-router';

import { parseReplenishmentSearch, type ReplenishmentSearch } from '@/features/analysis/replenishment/replenishment-search';
import { ReplenishmentScreen } from '@/features/analysis/replenishment/ReplenishmentScreen';

/** SCR-A01 Dozamawianie — the filters live in the URL. */
export const Route = createFileRoute('/supplier/inventory/analysis/replenishment')({
  validateSearch: (search: Record<string, unknown>): ReplenishmentSearch => parseReplenishmentSearch(search),
  component: ReplenishmentRoute,
});

function ReplenishmentRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <ReplenishmentScreen search={search} onSearchChange={(next) => void navigate({ search: next, replace: true })} />;
}
