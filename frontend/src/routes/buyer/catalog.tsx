import { createFileRoute, Outlet } from '@tanstack/react-router';

import type { CatalogSearch } from '@/features/buyer/catalog/CatalogScreen';

const str = (value: unknown) => (typeof value === 'string' && value ? value : undefined);

export const Route = createFileRoute('/buyer/catalog')({
  validateSearch: (search: Record<string, unknown>): CatalogSearch & { scenario?: string } => ({
    q: str(search.q),
    category: str(search.category),
    seller: str(search.seller),
    availability: str(search.availability),
    sort: str(search.sort),
    view: search.view === 'table' ? 'table' : undefined,
    scenario: str(search.scenario),
  }),
  component: Outlet,
  staticData: { crumb: { label: 'buyer.menu.catalog' } },
});
