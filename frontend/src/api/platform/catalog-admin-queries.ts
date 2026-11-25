import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario, isScenario } from '@/api/fixture-scenario';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';

import {
  catalogAdminCategoriesFixtures,
  categoryAttributesFixtures,
  duplicatePairsFixtures,
  masterProductsFixtures,
} from './catalog-admin-fixtures';
import type {
  CatalogAdminCategory,
  CategoryAttribute,
  DuplicatePair,
  MasterProductAdmin,
  MergeProductsInput,
  ProductHistoryEntry,
  ProductLifecycle,
  SaveCategoryAttributeInput,
  UpdateMasterProductInput,
} from './catalog-admin-types';

// TODO(api): svc-inventory master-catalog admin endpoints (vault 33 §8, flow 47: `duplicates`, `attributes`,
// `POST /catalog/products/{id}/merge`) are documented but not implemented — in fixture mode the hooks read and
// write the in-memory collections; otherwise they call the documented paths.

/** Query keys live under `['platform', …]` so the platform-wide invalidation also refreshes them. */
export const catalogAdminKeys = {
  all: ['platform', 'catalogAdmin'] as const,
  pairs: () => ['platform', 'catalogAdmin', 'pairs', fixtureScenario()] as const,
  pair: (id: string) => ['platform', 'catalogAdmin', 'pair', id] as const,
  categories: () => ['platform', 'catalogAdmin', 'categories'] as const,
  attributes: (categoryId: string) => ['platform', 'catalogAdmin', 'attributes', categoryId] as const,
  products: () => ['platform', 'catalogAdmin', 'products', fixtureScenario()] as const,
  product: (id: string) => ['platform', 'catalogAdmin', 'product', id] as const,
};

const notFound = (what: string) => new ApiError({ status: 404, code: 'NOT_FOUND', detail: `${what} not found` });
const no404Retry = (count: number, error: unknown) => !(error instanceof ApiError && error.status === 404) && count < 2;

/** Current operator name for history entries written by fixture mutations. */
function operatorName(): string {
  try {
    const user = JSON.parse(localStorage.getItem('user_data') ?? 'null') as { firstName?: string; lastName?: string } | null;
    const name = [user?.firstName, user?.lastName].filter(Boolean).join(' ');
    return name || 'Operator platformy';
  } catch {
    return 'Operator platformy';
  }
}

/** SCR-706 lifecycle of a product (DISCONTINUED with offers running out = PHASING_OUT). */
export const productLifecycle = (p: Pick<MasterProductAdmin, 'status' | 'phasingOut'>): ProductLifecycle =>
  p.status === 'DISCONTINUED' && p.phasingOut ? 'PHASING_OUT' : p.status;

function useInvalidateCatalogAdmin() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: catalogAdminKeys.all });
}

// ------------------------------------------------------------------------------------- duplicates

/** SCR-703 Kandydaci na duplikaty (`?scenario=empty` = E1 "Brak kandydatów"). */
export function useDuplicatePairsQuery() {
  return useQuery<DuplicatePair[]>({
    queryKey: catalogAdminKeys.pairs(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (isScenario('empty') ? [] : duplicatePairsFixtures.all()))
        : http<DuplicatePair[]>('/api/v1/catalog/duplicates'),
    staleTime: 30 * 1000,
  });
}

export function useDuplicatePairQuery(pairId: string) {
  return useQuery<DuplicatePair>({
    queryKey: catalogAdminKeys.pair(pairId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = duplicatePairsFixtures.find((p) => p.id === pairId);
            if (!found) throw notFound('Duplicate pair');
            return found;
          })
        : http<DuplicatePair>(`/api/v1/catalog/duplicates/${encodeURIComponent(pairId)}`),
    retry: no404Retry,
  });
}

function requirePendingPair(pairId: string): DuplicatePair {
  const pair = duplicatePairsFixtures.find((p) => p.id === pairId);
  if (!pair) throw notFound('Duplicate pair');
  if (pair.status !== 'PENDING') throw new ApiError({ status: 409, code: 'PAIR_ALREADY_DECIDED', detail: 'Pair already decided' });
  return pair;
}

/** DLG-704 → `POST /catalog/products/{B}/merge {targetId: A}` (422 MERGE_CYCLE; `?scenario=mergeCycle` = X1). */
export function useMergeProductsMutation() {
  const invalidate = useInvalidateCatalogAdmin();
  return useMutation({
    mutationFn: (input: MergeProductsInput) => {
      if (!fixturesEnabled()) {
        const pair = input.pairId;
        return http<DuplicatePair>(`/api/v1/catalog/duplicates/${encodeURIComponent(pair)}/merge`, {
          method: 'POST',
          body: { choices: input.choices },
        });
      }
      return fixtureResponse(() => {
        const pair = requirePendingPair(input.pairId);
        if (isScenario('mergeCycle')) {
          throw new ApiError({ status: 422, code: 'MERGE_CYCLE', detail: 'Products point at each other' });
        }
        const pick = <T,>(key: keyof MergeProductsInput['choices'], a: T, b: T) => (input.choices[key] === 'B' ? b : a);
        const now = new Date().toISOString();
        const actor = operatorName();
        const movedOffers = pair.b.offers.length;
        masterProductsFixtures.update(
          (p) => p.id === pair.b.productId,
          (p) => ({ ...p, status: 'MERGED', offers: 0, updatedAt: now })
        );
        masterProductsFixtures.update(
          (p) => p.id === pair.a.productId,
          (p) => ({
            ...p,
            name: pick('name', pair.a.name, pair.b.name),
            gtin: pick('gtin', pair.a.gtin, pair.b.gtin),
            brand: pick('brand', pair.a.brand, pair.b.brand),
            categoryName: pick('category', pair.a.categoryName, pair.b.categoryName),
            offers: p.offers + movedOffers,
            updatedAt: now,
            history: [{ id: fixtureId('h'), kind: 'MERGED', subject: pair.b.name, at: now, actor }, ...p.history],
          })
        );
        return duplicatePairsFixtures.update(
          (p) => p.id === pair.id,
          (p) => ({
            ...p,
            status: 'MERGED',
            a: { ...p.a, offers: [...p.a.offers, ...p.b.offers], watchers: p.a.watchers + p.b.watchers },
            b: { ...p.b, offers: [] },
          })
        )!;
      });
    },
    onSuccess: () => void invalidate(),
  });
}

/** SCR-704 "To różne produkty" → pair dismissed (status Różne), never proposed again. */
export function useDismissPairMutation() {
  const invalidate = useInvalidateCatalogAdmin();
  return useMutation({
    mutationFn: (pairId: string) =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            requirePendingPair(pairId);
            return duplicatePairsFixtures.update(
              (p) => p.id === pairId,
              (p) => ({ ...p, status: 'DIFFERENT' })
            )!;
          })
        : http<DuplicatePair>(`/api/v1/catalog/duplicates/${encodeURIComponent(pairId)}/dismiss`, { method: 'POST' }),
    onSuccess: () => void invalidate(),
  });
}

// ------------------------------------------------------------------------------------- attributes

export function useCatalogAdminCategoriesQuery() {
  return useQuery<CatalogAdminCategory[]>({
    queryKey: catalogAdminKeys.categories(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => catalogAdminCategoriesFixtures.all())
        : http<CatalogAdminCategory[]>('/api/v1/catalog/categories'),
    staleTime: 60 * 1000,
  });
}

/** Own attribute count per category (the category list shows own + inherited). */
export function useCategoryAttributeCountsQuery() {
  return useQuery<Record<string, number>>({
    queryKey: [...catalogAdminKeys.all, 'attributeCounts'],
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() =>
            categoryAttributesFixtures.all().reduce<Record<string, number>>((acc, a) => {
              acc[a.categoryId] = (acc[a.categoryId] ?? 0) + 1;
              return acc;
            }, {})
          )
        : http<Record<string, number>>('/api/v1/catalog/categories/attribute-counts'),
    staleTime: 60 * 1000,
  });
}

export function useCategoryAttributesQuery(categoryId: string) {
  return useQuery<CategoryAttribute[]>({
    queryKey: catalogAdminKeys.attributes(categoryId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => categoryAttributesFixtures.all().filter((a) => a.categoryId === categoryId))
        : http<CategoryAttribute[]>(`/api/v1/catalog/categories/${encodeURIComponent(categoryId)}/attributes`),
    enabled: Boolean(categoryId),
  });
}

/** DLG-705 Zapisz → create (`POST`) or update (`PUT`) a category attribute (409 ATTRIBUTE_EXISTS). */
export function useSaveCategoryAttributeMutation() {
  const invalidate = useInvalidateCatalogAdmin();
  return useMutation({
    mutationFn: (input: SaveCategoryAttributeInput) => {
      const { categoryId, attributeId, ...body } = input;
      if (!fixturesEnabled()) {
        const base = `/api/v1/catalog/categories/${encodeURIComponent(categoryId)}/attributes`;
        return attributeId
          ? http<CategoryAttribute>(`${base}/${encodeURIComponent(attributeId)}`, { method: 'PUT', body })
          : http<CategoryAttribute>(base, { method: 'POST', body });
      }
      return fixtureResponse(() => {
        const clash = categoryAttributesFixtures.find(
          (a) => a.categoryId === categoryId && a.id !== attributeId && a.name.trim().toLowerCase() === body.name.trim().toLowerCase()
        );
        if (clash) throw new ApiError({ status: 409, code: 'ATTRIBUTE_EXISTS', detail: 'Attribute already exists' });
        if (attributeId) {
          const updated = categoryAttributesFixtures.update(
            (a) => a.id === attributeId,
            (a) => ({ ...a, ...body })
          );
          if (!updated) throw notFound('Attribute');
          return updated;
        }
        const created: CategoryAttribute = { id: fixtureId('at'), categoryId, ...body };
        // Append (upsert prepends) so the new attribute is the last row, as in the catalog form order.
        categoryAttributesFixtures.set([...categoryAttributesFixtures.all(), created]);
        return created;
      });
    },
    onSuccess: () => void invalidate(),
  });
}

// --------------------------------------------------------------------------------------- products

/** SCR-706 Produkty katalogu (`?scenario=empty` = no products). */
export function useMasterProductsQuery() {
  return useQuery<MasterProductAdmin[]>({
    queryKey: catalogAdminKeys.products(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() =>
            isScenario('empty') ? [] : masterProductsFixtures.all().sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
          )
        : http<MasterProductAdmin[]>('/api/v1/catalog/products?scope=admin'),
    staleTime: 30 * 1000,
  });
}

export function useMasterProductQuery(productId: string) {
  return useQuery<MasterProductAdmin>({
    queryKey: catalogAdminKeys.product(productId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = masterProductsFixtures.find((p) => p.id === productId);
            if (!found) throw notFound('Master product');
            return found;
          })
        : http<MasterProductAdmin>(`/api/v1/catalog/products/${encodeURIComponent(productId)}`),
    retry: no404Retry,
  });
}

function historyEntry(kind: ProductHistoryEntry['kind']): ProductHistoryEntry {
  return { id: fixtureId('h'), kind, at: new Date().toISOString(), actor: operatorName() };
}

/** SCR-707 Zapisz → `PATCH /catalog/products/{id}`. */
export function useUpdateMasterProductMutation() {
  const invalidate = useInvalidateCatalogAdmin();
  return useMutation({
    mutationFn: (input: UpdateMasterProductInput) => {
      const { productId, ...body } = input;
      if (!fixturesEnabled()) {
        return http<MasterProductAdmin>(`/api/v1/catalog/products/${encodeURIComponent(productId)}`, { method: 'PATCH', body });
      }
      return fixtureResponse(() => {
        const updated = masterProductsFixtures.update(
          (p) => p.id === productId,
          (p) => ({ ...p, ...body, updatedAt: new Date().toISOString(), history: [historyEntry('EDITED'), ...p.history] })
        );
        if (!updated) throw notFound('Master product');
        return updated;
      });
    },
    onSuccess: () => void invalidate(),
  });
}

/**
 * SCR-707 "Wycofaj z katalogu" (DLG-011) → `POST /catalog/products/{id}/discontinue`: DISCONTINUED; with live
 * offers the card is "Wycofywany" until they run out (no new offers can be attached).
 */
export function useDiscontinueMasterProductMutation() {
  const invalidate = useInvalidateCatalogAdmin();
  return useMutation({
    mutationFn: (productId: string) => {
      if (!fixturesEnabled()) {
        return http<MasterProductAdmin>(`/api/v1/catalog/products/${encodeURIComponent(productId)}/discontinue`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const updated = masterProductsFixtures.update(
          (p) => p.id === productId,
          (p) => ({
            ...p,
            status: 'DISCONTINUED',
            phasingOut: p.offers > 0,
            updatedAt: new Date().toISOString(),
            history: [historyEntry('DISCONTINUED'), ...p.history],
          })
        );
        if (!updated) throw notFound('Master product');
        return updated;
      });
    },
    onSuccess: () => void invalidate(),
  });
}
