import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { emitFixtureEvent } from '@/api/fixture-bridge';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, pageContent } from '@/api/http';
import { useTenantId } from '@/api/tenant';

import { isValidGtin, normalizeGtin } from './gtin';
import {
  catalogProductFixtures,
  DEMO_SIMILARITY,
  proposalFixtures,
  SELLER_WAREHOUSES,
  sellerOfferFixtures,
  sellerOfferSummaryFixtures,
} from './seller-fixtures';
import type {
  CatalogMatch,
  CatalogProduct,
  CatalogSearchResult,
  NewProductDraft,
  ProductProposal,
  SellerOffer,
  SellerOfferSummary,
  SellerWarehouse,
  SubmitNewProductResult,
} from './seller-types';

const sellerKeys = {
  all: (tenant: string | undefined) => ['seller-catalog', tenant] as const,
  offers: (tenant: string | undefined) => ['seller-catalog', tenant, 'offers'] as const,
  summary: (tenant: string | undefined) => ['seller-catalog', tenant, 'summary'] as const,
  search: (tenant: string | undefined, gtin: string, name: string) => ['seller-catalog', tenant, 'search', gtin, name] as const,
  proposals: (tenant: string | undefined) => ['seller-catalog', tenant, 'proposals'] as const,
  warehouses: (tenant: string | undefined) => ['seller-catalog', tenant, 'warehouses'] as const,
};

const DAY = 86_400_000;

export function useSellerOffersQuery() {
  const tenant = useTenantId();
  return useQuery<SellerOffer[]>({
    queryKey: sellerKeys.offers(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => sellerOfferFixtures.all());
      // TODO(api): seller offers endpoint (REQ-034) is not in the gateway yet.
      return pageContent(await http<{ content?: SellerOffer[] } | SellerOffer[]>('/api/v1/seller/offers', { query: { page: 0, size: 20 } }));
    },
    staleTime: 30_000,
  });
}

export function useSellerOfferSummaryQuery() {
  const tenant = useTenantId();
  return useQuery<SellerOfferSummary>({
    queryKey: sellerKeys.summary(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => sellerOfferSummaryFixtures.all()[0]!);
      // TODO(api): KPI summary of the offers list.
      return http<SellerOfferSummary>('/api/v1/seller/offers/summary');
    },
    staleTime: 30_000,
  });
}

/** DLG-203: Wstrzymaj (PAUSED) or Archiwizuj (ARCHIVED). */
export function useChangeOfferStatusMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ offerId, action }: { offerId: string; action: 'pause' | 'archive' | 'resume' }) => {
      if (!fixturesEnabled()) {
        // TODO(api): offer lifecycle endpoints.
        return http<SellerOffer>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}/${action}`, { method: 'POST' });
      }
      const status = action === 'pause' ? 'PAUSED' : action === 'archive' ? 'ARCHIVED' : 'ACTIVE';
      return fixtureResponse(() =>
        sellerOfferFixtures.update(
          (o) => o.id === offerId,
          (o) => ({ ...o, status, updatedAt: new Date().toISOString() }),
        ),
      );
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: sellerKeys.all(tenant) }),
  });
}

function tokens(text: string): Set<string> {
  return new Set(
    text
      .toLowerCase()
      .replace(/[^\p{L}\p{N}\s]/gu, ' ')
      .split(/\s+/)
      .filter((t) => t.length > 1),
  );
}

/** Dice coefficient over word tokens — fallback "moderation engine" score for the demo. */
function tokenSimilarity(a: string, b: string): number {
  const ta = tokens(a);
  const tb = tokens(b);
  if (!ta.size || !tb.size) return 0;
  let common = 0;
  ta.forEach((t) => tb.has(t) && common++);
  return Math.round(((2 * common) / (ta.size + tb.size)) * 100) / 100;
}

export function searchCatalogFixture(gtinRaw: string, name: string): CatalogSearchResult {
  const gtin = normalizeGtin(gtinRaw);
  const products = catalogProductFixtures.all();
  const exactProduct = gtin ? products.find((p) => p.gtin === gtin) : undefined;
  const demo = DEMO_SIMILARITY[gtin];
  const similar: CatalogMatch[] = products
    .filter((p) => p.id !== exactProduct?.id)
    .map((p) => {
      const score = demo?.[p.id] ?? (name ? tokenSimilarity(name, `${p.name} ${p.brand}`) : 0);
      return { product: p, similarity: score, exact: false };
    })
    .filter((m) => m.similarity >= 0.5)
    .sort((a, b) => b.similarity - a.similarity)
    .slice(0, 5);
  return {
    query: { gtin, name },
    exact: exactProduct ? { product: exactProduct, similarity: 1, exact: true } : null,
    similar,
  };
}

/** SCR-206 search (GTIN and/or name). `null` params = not searched yet. */
export function useCatalogSearchQuery(params: { gtin: string; name: string } | null) {
  const tenant = useTenantId();
  return useQuery<CatalogSearchResult>({
    queryKey: sellerKeys.search(tenant, params?.gtin ?? '', params?.name ?? ''),
    enabled: params !== null,
    queryFn: async () => {
      const { gtin, name } = params!;
      if (fixturesEnabled()) return fixtureResponse(() => searchCatalogFixture(gtin, name));
      // TODO(api): master catalog search with similarity (REQ-033).
      return http<CatalogSearchResult>('/api/v1/catalog/master/search', { query: { gtin, q: name } });
    },
    staleTime: 60_000,
  });
}

/** Master product by GTIN (SCR-208 duplicate check → DLG-206). */
export function findCatalogProductByGtin(gtin: string): CatalogProduct | undefined {
  return catalogProductFixtures.find((p) => p.gtin === normalizeGtin(gtin));
}

export function useProductProposalsQuery() {
  const tenant = useTenantId();
  return useQuery<ProductProposal[]>({
    queryKey: sellerKeys.proposals(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => proposalFixtures.all());
      // TODO(api): my product proposals (REQ-035).
      return pageContent(await http<{ content?: ProductProposal[] } | ProductProposal[]>('/api/v1/catalog/proposals/mine'));
    },
    staleTime: 30_000,
  });
}

export function useSellerWarehousesQuery() {
  const tenant = useTenantId();
  return useQuery<SellerWarehouse[]>({
    queryKey: sellerKeys.warehouses(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => SELLER_WAREHOUSES);
      // TODO(api): seller warehouses (SCR-805 locations).
      return pageContent(await http<{ content?: SellerWarehouse[] } | SellerWarehouse[]>('/api/v1/seller/warehouses'));
    },
    staleTime: 5 * 60_000,
  });
}

/** Result path of SCR-211 (82): offer to an existing product links automatically; otherwise review or provisional. */
export function proposalOutcome(draft: NewProductDraft): SubmitNewProductResult['outcome'] {
  if (draft.mode === 'offer') return 'AUTO_LINKED';
  return draft.bestSimilarity >= 0.9 ? 'IN_REVIEW' : 'PROVISIONAL_CREATED';
}

function fixtureSubmit(draft: NewProductDraft): SubmitNewProductResult {
  const now = new Date();
  const outcome = proposalOutcome(draft);
  if (draft.mode === 'proposal') {
    if (!isValidGtin(draft.product.gtin)) throw new ApiError({ status: 422, code: 'GTIN_INVALID', detail: 'GTIN check digit' });
    if (findCatalogProductByGtin(draft.product.gtin)) throw new ApiError({ status: 409, code: 'GTIN_EXISTS', detail: 'GTIN exists' });
  }
  const master = draft.mode === 'offer' ? draft.masterProduct : null;
  if (master && sellerOfferFixtures.find((o) => o.masterProductId === master.id)) {
    throw new ApiError({ status: 409, code: 'OFFER_EXISTS', detail: 'Offer exists' });
  }
  const name = master?.name ?? draft.product.name;
  const gtin = master?.gtin ?? normalizeGtin(draft.product.gtin);
  const net = draft.price.netPrice;
  const cost = Number(draft.price.unitCost || 0);
  const marginPct = Number(net) > 0 ? Math.round(((Number(net) - cost) / Number(net)) * 1000) / 10 : 0;
  const provisionalUntil = outcome === 'PROVISIONAL_CREATED' ? new Date(now.getTime() + 30 * DAY).toISOString() : null;
  const offerId = fixtureId('off');
  const masterProductId = master?.id ?? fixtureId('mp');

  sellerOfferFixtures.upsert(
    {
      id: offerId,
      masterProductId,
      productName: name,
      gtin,
      sku: draft.offer.sku,
      category: master?.category ?? draft.product.category,
      unit: 'szt.',
      netPrice: net,
      unitCost: draft.price.unitCost || '0',
      marginPct,
      available: draft.stock.later ? 0 : draft.stock.quantity,
      status: outcome === 'IN_REVIEW' ? 'DRAFT' : 'ACTIVE',
      masterStatus: outcome === 'AUTO_LINKED' ? 'ACTIVE' : 'PROVISIONAL',
      provisionalUntil,
      priceSource: draft.price.mode === 'rule' ? 'MARKUP_RULE' : 'MANUAL',
      tiers: draft.price.tiers,
      moq: draft.offer.moq,
      multiple: draft.offer.multiple,
      batchPolicy: draft.offer.batchPolicy,
      warehouseIds: draft.stock.later ? [] : [draft.stock.warehouseId],
      attributes: {},
      reservations: { orders: 0, quantity: 0 },
      updatedAt: now.toISOString(),
    },
    (o) => o.id,
  );
  if (outcome === 'AUTO_LINKED' || outcome === 'PROVISIONAL_CREATED') {
    const summary = sellerOfferSummaryFixtures.all()[0]!;
    sellerOfferSummaryFixtures.set([{ ...summary, activeTotal: summary.activeTotal + 1 }]);
  }

  const proposalId = fixtureId('prop');
  const statusByOutcome = { AUTO_LINKED: 'LINKED', IN_REVIEW: 'IN_REVIEW', PROVISIONAL_CREATED: 'PROVISIONAL_CREATED' } as const;
  proposalFixtures.upsert(
    {
      id: proposalId,
      productName: name,
      gtin,
      status: statusByOutcome[outcome],
      submittedAt: now.toISOString(),
      expiresAt: provisionalUntil,
      linkedProductName: outcome === 'AUTO_LINKED' ? name : null,
      rejectReason: null,
      draft,
      history: [
        { at: now.toISOString(), event: 'submitted' },
        {
          at: now.toISOString(),
          event: outcome === 'AUTO_LINKED' ? 'autoLinked' : outcome === 'IN_REVIEW' ? 'review' : 'provisional',
        },
      ],
    },
    (p) => p.id,
  );
  // ProductProposed → moderation queue SCR-701 (fixture hand-off, api/fixture-bridge).
  if (outcome === 'IN_REVIEW' || outcome === 'PROVISIONAL_CREATED') {
    emitFixtureEvent({
      type: 'proposal.submitted',
      sellerProposalId: proposalId,
      offerId,
      sellerName: 'ChemPol S.A.',
      status: outcome,
      name,
      brand: draft.product.brand,
      gtin,
      category: draft.product.category,
      unit: draft.product.unit,
      perPallet: draft.product.perPallet,
      sdsAttached: draft.product.attributes.sds === 'attached',
      volumeL: draft.product.attributes.capacity || null,
      ph: draft.product.attributes.ph || null,
      weightKg: draft.product.grossWeightKg || null,
      similarity: draft.bestSimilarity,
      photos: draft.product.photos.map((photo) => ({ name: photo.name, size: photo.size })),
      submittedAt: now.toISOString(),
    });
  }
  const warehouse = SELLER_WAREHOUSES.find((w) => w.id === draft.stock.warehouseId);
  const receiptDraft = !draft.stock.later && draft.stock.quantity > 0 && warehouse ? `PZ/${warehouse.code}/2026/11/0043` : null;
  return { outcome, proposalId, offerId, receiptDraft };
}

/** SCR-211 Wyślij: creates the offer (+ proposal for a new product) and, with stock, a PZ draft. */
export function useSubmitNewProductMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (draft: NewProductDraft): Promise<SubmitNewProductResult> => {
      if (fixturesEnabled()) return fixtureResponse(() => fixtureSubmit(draft));
      // TODO(api): POST /catalog/proposals or /seller/offers depending on the mode.
      return http<SubmitNewProductResult>(draft.mode === 'offer' ? '/api/v1/seller/offers' : '/api/v1/catalog/proposals', {
        method: 'POST',
        body: draft,
      });
    },
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: sellerKeys.all(tenant) }),
        // The moderation queue (SCR-701) of the platform persona lists the new proposal.
        queryClient.invalidateQueries({ queryKey: ['platform'] }),
      ]),
  });
}
