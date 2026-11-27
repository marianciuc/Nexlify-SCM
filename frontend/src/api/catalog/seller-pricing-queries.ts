import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { useTenantId } from '@/api/tenant';

import { sellerOfferFixtures } from './seller-fixtures';
import {
  contractFixtures,
  defaultPricingState,
  markupRuleFixtures,
  offerPricingFixtures,
  priceListFixtures,
  SALES_MANAGER,
  type OfferPricingState,
} from './seller-pricing-fixtures';
import { applyMarkup, contractStatus, marginPct, MIN_MARGIN_PCT, minPriceFor, priceListStatus, ruleFor } from './seller-pricing-math';
import type {
  ChannelPrice,
  MarginViolation,
  MarkupRule,
  OfferDetail,
  OverrideMarginInput,
  PriceContract,
  PriceList,
  SaveContractInput,
  SaveOfferPriceInput,
  SavePackagingInput,
  SaveTiersInput,
} from './seller-pricing-types';
import type { SellerOffer } from './seller-types';

/** Owner who approves margin exceptions in the demo company (DLG-202 "Zatwierdził"). */
const OWNER_NAME = 'J. Wiśniewski';

const keys = {
  all: (tenant: string | undefined) => ['seller-catalog', tenant] as const,
  offer: (tenant: string | undefined, id: string) => ['seller-catalog', tenant, 'offer', id] as const,
  priceLists: (tenant: string | undefined) => ['seller-catalog', tenant, 'price-lists'] as const,
  rules: (tenant: string | undefined) => ['seller-catalog', tenant, 'markup-rules'] as const,
  contracts: (tenant: string | undefined) => ['seller-catalog', tenant, 'contracts'] as const,
  contract: (tenant: string | undefined, id: string) => ['seller-catalog', tenant, 'contracts', id] as const,
};

/** Quantities strictly increasing, prices > 0 and strictly decreasing (same rules as TierPriceTable). */
const tiersMonotonic = (tiers: ReadonlyArray<{ minQty: number; unitPrice: string }>) =>
  tiers.every((t, i) => {
    const price = Number(t.unitPrice);
    if (!Number.isInteger(t.minQty) || t.minQty < 1 || !(price > 0)) return false;
    const prev = tiers[i - 1];
    return !prev || (t.minQty > prev.minQty && price < Number(prev.unitPrice));
  });

const marginError = (detail: unknown) => new ApiError({ status: 422, code: 'MARGIN_BELOW_MIN', detail: JSON.stringify(detail) });

/** Violations carried by a 422 MARGIN_BELOW_MIN from the price list / contract endpoints. */
export function marginViolations(error: unknown): MarginViolation[] {
  if (!(error instanceof ApiError) || error.code !== 'MARGIN_BELOW_MIN' || !error.detail) return [];
  try {
    const parsed = JSON.parse(error.detail) as MarginViolation[] | MarginViolation;
    return Array.isArray(parsed) ? parsed : [parsed];
  } catch {
    return [];
  }
}

function pricingState(offer: SellerOffer): OfferPricingState {
  return (
    offerPricingFixtures.find((s) => s.offerId === offer.id) ??
    defaultPricingState(offer.id, offer.netPrice, offer.available, offer.priceSource === 'MARKUP_RULE' ? 'rule' : 'manual')
  );
}

function savePricingState(state: OfferPricingState) {
  offerPricingFixtures.upsert(state, (s) => s.offerId);
}

function channelsFor(offer: SellerOffer): ChannelPrice[] {
  const lists: ChannelPrice[] = priceListFixtures
    .all()
    .filter((l) => priceListStatus(l) === 'ACTIVE')
    .flatMap((l) =>
      l.items
        .filter((i) => i.offerId === offer.id)
        .map((i) => ({ kind: 'priceList' as const, id: l.id, name: l.name, netPrice: i.netPrice, minQty: null, buyersCount: l.buyers.length || null, validTo: l.validTo })),
    );
  const contracts: ChannelPrice[] = contractFixtures
    .all()
    .filter((c) => contractStatus(c) !== 'ENDED')
    .flatMap((c) =>
      c.lines
        .filter((line) => line.offerId === offer.id)
        .map((line) => ({ kind: 'contract' as const, id: c.id, name: c.buyer, netPrice: line.netPrice, minQty: line.minQty, buyersCount: 1, validTo: c.validTo })),
    );
  return [...lists, ...contracts];
}

export function offerDetailFixture(offerId: string): OfferDetail {
  const offer = sellerOfferFixtures.find((o) => o.id === offerId);
  if (!offer) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: offerId });
  const state = pricingState(offer);
  const channels = channelsFor(offer);
  const lowestChannel = channels.reduce<ChannelPrice | null>((low, c) => (!low || Number(c.netPrice) < Number(low.netPrice) ? c : low), null);
  return {
    offer,
    mode: state.mode,
    override: state.override,
    history: state.history,
    stock: state.stock,
    leadTimeDays: state.leadTimeDays,
    packaging: state.packaging,
    channels,
    rule: ruleFor(offer, markupRuleFixtures.all()),
    lowestChannel,
  };
}

/** SCR-203 Oferta — szczegóły. */
export function useOfferDetailQuery(offerId: string) {
  const tenant = useTenantId();
  return useQuery<OfferDetail>({
    queryKey: keys.offer(tenant, offerId),
    queryFn: async () => {
      // TODO(api): GET /api/v1/seller/offers/{id} with pricing extras.
      if (!fixturesEnabled()) return http<OfferDetail>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}`);
      return fixtureResponse(() => offerDetailFixture(offerId));
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

function useSellerPricingMutation<TInput, TResult>(run: (input: TInput) => TResult, real: (input: TInput) => Promise<TResult>) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: TInput) => (fixturesEnabled() ? fixtureResponse(() => run(input)) : real(input)),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
  });
}

function writeOfferPrice(offer: SellerOffer, netPrice: string, source: SellerOffer['priceSource'], event: 'manual' | 'rule' | 'override') {
  const state = pricingState(offer);
  sellerOfferFixtures.update(
    (o) => o.id === offer.id,
    (o) => ({
      ...o,
      netPrice,
      priceSource: source,
      marginPct: marginPct(netPrice, o.unitCost),
      tiers: [{ minQty: o.tiers[0]?.minQty ?? 1, unitPrice: netPrice }, ...o.tiers.slice(1)],
      updatedAt: new Date().toISOString(),
    }),
  );
  savePricingState({
    ...state,
    mode: source === 'MARKUP_RULE' ? 'rule' : 'manual',
    history: [{ at: new Date().toISOString(), netPrice, source, by: SALES_MANAGER, event }, ...state.history],
  });
}

/** SCR-203.02 Zapisz cenę: 422 MARGIN_BELOW_MIN below 5 % unless an approved exception covers the price. */
export function useSaveOfferPriceMutation() {
  return useSellerPricingMutation<SaveOfferPriceInput, SellerOffer>(
    ({ offerId, mode, netPrice }) => {
      const offer = sellerOfferFixtures.find((o) => o.id === offerId);
      if (!offer) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: offerId });
      const rule = ruleFor(offer, markupRuleFixtures.all());
      const price = mode === 'rule' && rule ? applyMarkup(offer.unitCost, rule.markupPct, rule.rounding) : netPrice;
      const margin = marginPct(price, offer.unitCost);
      const override = pricingState(offer).override;
      const covered = override && Number(price) >= Number(override.netPrice) && override.validUntil.slice(0, 10) >= new Date().toISOString().slice(0, 10);
      if (margin < MIN_MARGIN_PCT && !covered) {
        throw marginError({ offerId, productName: offer.productName, marginPct: margin, minPrice: minPriceFor(offer.unitCost) });
      }
      writeOfferPrice(offer, price, mode === 'rule' ? 'MARKUP_RULE' : 'MANUAL', mode === 'rule' ? 'rule' : 'manual');
      return sellerOfferFixtures.find((o) => o.id === offerId)!;
    },
    // TODO(api): PUT /api/v1/seller/offers/{id}/price
    ({ offerId, ...body }) => http<SellerOffer>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}/price`, { method: 'PUT', body }),
  );
}

/** DLG-201 Zapisz progi: 422 TIERS_NOT_MONOTONIC. The first tier is the base price. */
export function useSaveOfferTiersMutation() {
  return useSellerPricingMutation<SaveTiersInput, SellerOffer>(
    ({ offerId, tiers }) => {
      const offer = sellerOfferFixtures.find((o) => o.id === offerId);
      if (!offer) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: offerId });
      const normalized = tiers.map((t) => ({ minQty: Number(t.minQty), unitPrice: Number(String(t.unitPrice).replace(',', '.')).toFixed(2) }));
      if (!tiersMonotonic(normalized) || isScenario('tiersNotMonotonic')) {
        throw new ApiError({ status: 422, code: 'TIERS_NOT_MONOTONIC', detail: offerId });
      }
      const state = pricingState(offer);
      sellerOfferFixtures.update(
        (o) => o.id === offerId,
        (o) => ({ ...o, tiers: normalized, netPrice: normalized[0]!.unitPrice, marginPct: marginPct(normalized[0]!.unitPrice, o.unitCost), updatedAt: new Date().toISOString() }),
      );
      savePricingState({
        ...state,
        history: [{ at: new Date().toISOString(), netPrice: normalized[0]!.unitPrice, source: offer.priceSource, by: SALES_MANAGER, event: 'tiers' }, ...state.history],
      });
      return sellerOfferFixtures.find((o) => o.id === offerId)!;
    },
    // TODO(api): PUT /api/v1/seller/offers/{id}/tiers
    ({ offerId, tiers }) => http<SellerOffer>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}/tiers`, { method: 'PUT', body: { tiers } }),
  );
}

/** DLG-202 Zatwierdź nadpisanie: saves the price below the minimum with an audited exception (OWN only). */
export function useOverrideMarginMutation() {
  return useSellerPricingMutation<OverrideMarginInput, SellerOffer>(
    ({ offerId, netPrice, reason, validUntil, comment }) => {
      const offer = sellerOfferFixtures.find((o) => o.id === offerId);
      if (!offer) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: offerId });
      writeOfferPrice(offer, netPrice, 'MANUAL', 'override');
      const state = pricingState(offer);
      savePricingState({ ...state, override: { reason, validUntil, comment, netPrice, approvedBy: OWNER_NAME, approvedAt: new Date().toISOString() } });
      return sellerOfferFixtures.find((o) => o.id === offerId)!;
    },
    // TODO(api): POST /api/v1/seller/offers/{id}/margin-override (audited)
    ({ offerId, ...body }) => http<SellerOffer>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}/margin-override`, { method: 'POST', body }),
  );
}

/** SCR-203 Opakowanie: 422 PACKAGING_INVALID when the multiple does not divide the MOQ or a value is not positive. */
export function useSavePackagingMutation() {
  return useSellerPricingMutation<SavePackagingInput, SellerOffer>(
    ({ offerId, moq, multiple, packaging }) => {
      const offer = sellerOfferFixtures.find((o) => o.id === offerId);
      if (!offer) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: offerId });
      if (multiple < 1 || moq < 1 || moq % multiple !== 0 || packaging.cartonsPerPallet < 1 || packaging.unitsPerCarton < 1) {
        throw new ApiError({ status: 422, code: 'PACKAGING_INVALID', detail: offerId });
      }
      sellerOfferFixtures.update((o) => o.id === offerId, (o) => ({ ...o, moq, multiple, updatedAt: new Date().toISOString() }));
      savePricingState({ ...pricingState(offer), packaging });
      return sellerOfferFixtures.find((o) => o.id === offerId)!;
    },
    // Vault 33 §3: packaging lives on the master product; the offer keeps MOQ / multiple (the offer endpoint is a facade).
    async ({ offerId, moq, multiple, packaging, masterProductId, packagingChanged }) => {
      if (packagingChanged && masterProductId) {
        await http(`/api/v1/catalog/products/${encodeURIComponent(masterProductId)}/packaging`, { method: 'PUT', body: packaging });
      }
      return http<SellerOffer>(`/api/v1/seller/offers/${encodeURIComponent(offerId)}/packaging`, {
        method: 'PUT',
        body: packagingChanged && !masterProductId ? { moq, multiple, packaging } : { moq, multiple },
      });
    },
  );
}

// ---------------------------------------------------------------------------------------------- price lists

/** SCR-204 Cenniki (`?scenario=empty` → E1). */
export function usePriceListsQuery() {
  const tenant = useTenantId();
  return useQuery<PriceList[]>({
    queryKey: keys.priceLists(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/seller/price-lists
      if (!fixturesEnabled()) return http<PriceList[]>('/api/v1/seller/price-lists');
      return fixtureResponse(() => (isScenario('empty') ? [] : priceListFixtures.all()));
    },
  });
}

function violationsFor(items: ReadonlyArray<{ offerId: string; netPrice: string }>): MarginViolation[] {
  return items.flatMap((item) => {
    const offer = sellerOfferFixtures.find((o) => o.id === item.offerId);
    if (!offer) return [];
    const margin = marginPct(item.netPrice, offer.unitCost);
    return margin < MIN_MARGIN_PCT ? [{ offerId: offer.id, productName: offer.productName, marginPct: margin, minPrice: minPriceFor(offer.unitCost) }] : [];
  });
}

/** DLG-204 Zapisz cennik: 422 MARGIN_BELOW_MIN per line. */
export function useSavePriceListMutation() {
  return useSellerPricingMutation<Omit<PriceList, 'id'> & { id?: string }, PriceList>(
    (input) => {
      const violations = violationsFor(input.items);
      if (violations.length) throw marginError(violations);
      const list: PriceList = { ...input, id: input.id ?? `pl-${Date.now().toString(36)}` };
      priceListFixtures.upsert(list, (l) => l.id);
      // Offers in an active price list carry the "Cennik" price source on SCR-202.
      const ids = new Set(list.items.map((i) => i.offerId));
      if (priceListStatus(list) === 'ACTIVE') sellerOfferFixtures.update((o) => ids.has(o.id) && o.priceSource === 'MANUAL', (o) => ({ ...o, priceSource: 'PRICE_LIST' }));
      return list;
    },
    // TODO(api): PUT /api/v1/seller/price-lists/{id}
    (input) => http<PriceList>(`/api/v1/seller/price-lists${input.id ? `/${encodeURIComponent(input.id)}` : ''}`, { method: input.id ? 'PUT' : 'POST', body: input }),
  );
}

// ---------------------------------------------------------------------------------------------- markup rules

/** SCR-205 Reguły narzutu (`?scenario=empty` → E1). */
export function useMarkupRulesQuery() {
  const tenant = useTenantId();
  return useQuery<MarkupRule[]>({
    queryKey: keys.rules(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/seller/markup-rules
      if (!fixturesEnabled()) return http<MarkupRule[]>('/api/v1/seller/markup-rules');
      return fixtureResponse(() => (isScenario('empty') ? [] : markupRuleFixtures.all()));
    },
  });
}

/** Offers governed by each rule (product > category > default). */
export function offersPerRule(rules: ReadonlyArray<MarkupRule>, offers: ReadonlyArray<SellerOffer>): Record<string, number> {
  const counts: Record<string, number> = Object.fromEntries(rules.map((r) => [r.id, 0]));
  for (const offer of offers) {
    if (offer.status === 'ARCHIVED') continue;
    const rule = ruleFor(offer, rules);
    if (rule) counts[rule.id] = (counts[rule.id] ?? 0) + 1;
  }
  return counts;
}

/** DLG-205 Zapisz regułę: the minimum margin cannot go below the platform minimum (5 %). */
export function useSaveMarkupRuleMutation() {
  return useSellerPricingMutation<Omit<MarkupRule, 'id'> & { id?: string }, MarkupRule>(
    (input) => {
      if (input.minMarginPct < MIN_MARGIN_PCT) throw new ApiError({ status: 422, code: 'MARGIN_BELOW_MIN', detail: 'minMarginPct' });
      const rule: MarkupRule = { ...input, id: input.id ?? `mr-${Date.now().toString(36)}` };
      markupRuleFixtures.upsert(rule, (r) => r.id);
      return rule;
    },
    // TODO(api): PUT /api/v1/seller/markup-rules/{id}
    (input) => http<MarkupRule>(`/api/v1/seller/markup-rules${input.id ? `/${encodeURIComponent(input.id)}` : ''}`, { method: input.id ? 'PUT' : 'POST', body: input }),
  );
}

/** SCR-205.02 Przelicz ceny: offers priced by rule get cost × (1 + k), never below the rule's minimum margin. */
export function useRecalculatePricesMutation() {
  return useSellerPricingMutation<void, number>(
    () => {
      const rules = markupRuleFixtures.all();
      let count = 0;
      for (const offer of sellerOfferFixtures.all()) {
        if (offer.priceSource !== 'MARKUP_RULE' || offer.status === 'ARCHIVED') continue;
        const rule = ruleFor(offer, rules);
        if (!rule) continue;
        let price = applyMarkup(offer.unitCost, rule.markupPct, rule.rounding);
        if (marginPct(price, offer.unitCost) < rule.minMarginPct) price = minPriceFor(offer.unitCost, rule.minMarginPct);
        if (price !== offer.netPrice) writeOfferPrice(offer, price, 'MARKUP_RULE', 'rule');
        count += 1;
      }
      return count;
    },
    // TODO(api): POST /api/v1/seller/markup-rules:reprice
    () => http<number>('/api/v1/seller/markup-rules:reprice', { method: 'POST' }),
  );
}

// ---------------------------------------------------------------------------------------------- contracts

/** SCR-215 Umowy cenowe (`?scenario=empty` → E1). */
export function useContractsQuery() {
  const tenant = useTenantId();
  return useQuery<PriceContract[]>({
    queryKey: keys.contracts(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/seller/contracts
      if (!fixturesEnabled()) return http<PriceContract[]>('/api/v1/seller/contracts');
      return fixtureResponse(() => (isScenario('empty') ? [] : contractFixtures.all()));
    },
  });
}

/** SCR-216 Umowa — szczegóły. */
export function useContractQuery(contractId: string) {
  const tenant = useTenantId();
  return useQuery<PriceContract>({
    queryKey: keys.contract(tenant, contractId),
    queryFn: async () => {
      // TODO(api): GET /api/v1/seller/contracts/{id}
      if (!fixturesEnabled()) return http<PriceContract>(`/api/v1/seller/contracts/${encodeURIComponent(contractId)}`);
      return fixtureResponse(() => {
        const contract = contractFixtures.find((c) => c.id === contractId);
        if (!contract) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: contractId });
        return contract;
      });
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

function nextContractNumber(): string {
  const max = contractFixtures.all().reduce((m, c) => Math.max(m, Number(c.number.split('/').pop())), 0);
  return `UM/2026/${String(max + 1).padStart(2, '0')}`;
}

/**
 * DLG-210 Zapisz umowę: creates a contract with one line, or (with `id`) updates the period and adds / replaces
 * the line of the chosen product. 422 MARGIN_BELOW_MIN below 5 %.
 */
export function useSaveContractMutation() {
  return useSellerPricingMutation<SaveContractInput, PriceContract>(
    ({ id, buyer, offerId, netPrice, minQty, validFrom, validTo }) => {
      const violations = violationsFor([{ offerId, netPrice }]);
      if (violations.length) throw marginError(violations);
      const now = new Date().toISOString();
      const productName = sellerOfferFixtures.find((o) => o.id === offerId)?.productName;
      const line = { offerId, netPrice, minQty };
      if (id) {
        const updated = contractFixtures.update(
          (c) => c.id === id,
          (c) => {
            const exists = c.lines.some((l) => l.offerId === offerId);
            return {
              ...c,
              validFrom,
              validTo,
              lines: exists ? c.lines.map((l) => (l.offerId === offerId ? line : l)) : [...c.lines, line],
              history: [{ at: now, by: SALES_MANAGER, event: exists ? 'updated' : 'lineAdded', subject: productName }, ...c.history],
            };
          },
        );
        if (!updated) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: id });
        return updated;
      }
      const number = nextContractNumber();
      const contract: PriceContract = {
        id: number,
        number,
        buyer,
        lines: [line],
        validFrom,
        validTo,
        ended: false,
        history: [{ at: now, by: SALES_MANAGER, event: 'created' }],
      };
      contractFixtures.upsert(contract, (c) => c.id);
      return contract;
    },
    // TODO(api): POST/PUT /api/v1/seller/contracts
    (input) => http<PriceContract>(`/api/v1/seller/contracts${input.id ? `/${encodeURIComponent(input.id)}` : ''}`, { method: input.id ? 'PUT' : 'POST', body: input }),
  );
}

/** SCR-216.02 Zakończ umowę (DLG-011 confirmation). */
export function useEndContractMutation() {
  return useSellerPricingMutation<{ id: string }, PriceContract>(
    ({ id }) => {
      const today = new Date().toISOString().slice(0, 10);
      const updated = contractFixtures.update(
        (c) => c.id === id,
        (c) => ({ ...c, ended: true, validTo: c.validTo > today ? today : c.validTo, history: [{ at: new Date().toISOString(), by: SALES_MANAGER, event: 'ended' }, ...c.history] }),
      );
      if (!updated) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: id });
      return updated;
    },
    // TODO(api): POST /api/v1/seller/contracts/{id}/end
    ({ id }) => http<PriceContract>(`/api/v1/seller/contracts/${encodeURIComponent(id)}/end`, { method: 'POST' }),
  );
}
