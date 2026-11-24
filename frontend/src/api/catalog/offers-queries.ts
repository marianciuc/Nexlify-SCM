import { useQuery } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { CATALOG_CATEGORIES, DEMO_SELLERS, masterProductsFixtures } from './offers-fixtures';
import { activeOffers, bestOffer, lowestOfferPrice, toGrosze } from './offers-pricing';
import type { CatalogFilters, CatalogPage, MasterProduct } from './offers-types';

const normalize = (value: string) => value.toLocaleLowerCase('pl-PL').normalize('NFD').replace(/\p{Diacritic}/gu, '');

/** Fixture search: name / GTIN, category, seller, in-stock, sort (SCR-102 FilterBar). */
export function filterCatalog(products: MasterProduct[], filters: CatalogFilters): MasterProduct[] {
  const q = normalize(filters.q?.trim() ?? '');
  const list = products
    .filter((p) => p.status !== 'MERGED')
    .filter((p) => !q || normalize(p.name).includes(q) || p.gtin.includes(q))
    .filter((p) => !filters.category || p.categoryId === filters.category)
    .filter((p) => !filters.seller || activeOffers(p).some((o) => o.seller.id === filters.seller))
    .filter((p) => filters.availability !== 'now' || activeOffers(p).some((o) => o.stock > 0));
  const price = (p: MasterProduct) => {
    const best = bestOffer(p);
    return best ? toGrosze(lowestOfferPrice(best)) : Number.POSITIVE_INFINITY;
  };
  if (filters.sort === 'priceAsc') return [...list].sort((a, b) => price(a) - price(b));
  if (filters.sort === 'priceDesc') return [...list].sort((a, b) => price(b) - price(a));
  return list;
}

/** SCR-102 Katalog produktów: master products with their offers (best offer, "od X zł netto"). */
export function useCatalogQuery(filters: CatalogFilters) {
  const tenant = useTenantId();
  return useQuery<CatalogPage>({
    queryKey: queryKeys.purchasing.catalog(tenant, filters),
    queryFn: async () => {
      if (!fixturesEnabled()) {
        // TODO(api): GET /api/v1/catalog/master-products (search + facets) is not implemented in the gateway.
        return http<CatalogPage>('/api/v1/catalog/master-products', { query: { ...filters } });
      }
      return fixtureResponse(() => {
        const all = masterProductsFixtures.all();
        return {
          items: isScenario('empty') ? [] : filterCatalog(all, filters),
          totalProducts: all.filter((p) => p.status !== 'MERGED').length,
          totalSellers: Object.keys(DEMO_SELLERS).length,
          categories: CATALOG_CATEGORIES,
          sellers: Object.values(DEMO_SELLERS),
        };
      });
    },
    placeholderData: (previous) => previous,
    staleTime: 30 * 1000,
  });
}

/** SCR-103 Karta produktu. 404 → `ApiError` NOT_FOUND; MERGED products carry `mergedIntoId` (S2 → 301). */
export function useMasterProductQuery(masterProductId: string) {
  const tenant = useTenantId();
  return useQuery<MasterProduct>({
    queryKey: queryKeys.purchasing.product(tenant, masterProductId),
    queryFn: async () => {
      if (!fixturesEnabled()) {
        // TODO(api): GET /api/v1/catalog/master-products/{id} with offers.
        return http<MasterProduct>(`/api/v1/catalog/master-products/${encodeURIComponent(masterProductId)}`);
      }
      return fixtureResponse(() => {
        const product = masterProductsFixtures.find((p) => p.id === masterProductId);
        if (!product) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: masterProductId });
        if (isScenario('provisional')) return { ...product, status: 'PROVISIONAL' as const };
        if (isScenario('noOffers')) return { ...product, offers: [] };
        return product;
      });
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

/** Current offers by id (cart re-validation: price changes, paused offers — SCR-104 S). */
export function useOffersByIdQuery(offerIds: string[]) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: queryKeys.purchasing.offers(tenant, offerIds),
    enabled: offerIds.length > 0,
    queryFn: async () => {
      if (!fixturesEnabled()) {
        // TODO(api): POST /api/v1/catalog/offers:batchGet.
        return http<MasterProduct['offers']>('/api/v1/catalog/offers', { query: { ids: offerIds.join(',') } });
      }
      return fixtureResponse(() => {
        const offers = masterProductsFixtures.all().flatMap((p) => p.offers);
        return offers
          .filter((o) => offerIds.includes(o.id))
          .map((o) => (isScenario('offerPaused') && o.seller.id === DEMO_SELLERS.pakserwis.id ? { ...o, status: 'PAUSED' as const } : o));
      });
    },
  });
}
