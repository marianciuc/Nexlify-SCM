import { createFileRoute } from '@tanstack/react-router';

import { parseSettlementsSearch, type SettlementsSearch } from '@/features/settlements/settlements/settlements-search';
import { SettlementsScreen } from '@/features/settlements/settlements/SettlementsScreen';

/** SCR-F05 Rozrachunki — the tab and its filters live in the URL. */
export const Route = createFileRoute('/supplier/inventory/finance/settlements/')({
  validateSearch: (search: Record<string, unknown>): SettlementsSearch => parseSettlementsSearch(search),
  component: SettlementsRoute,
});

function SettlementsRoute() {
  const search = Route.useSearch();
  const navigate = Route.useNavigate();
  return <SettlementsScreen search={search} onSearchChange={next => void navigate({ search: next, replace: true })} />;
}
