import { createFixtureCollection } from '@/api/fixture-store';

import type {
  MarkupRule,
  OfferMarginOverride,
  OfferPackaging,
  OfferWarehouseStock,
  PriceContract,
  PriceHistoryEntry,
  PriceList,
  PriceMode,
} from './seller-pricing-types';

// TODO(api): pricing endpoints of note 35 §7 (price lists, markup rules, contracts, margin override) are not in the
// gateway yet. Demo set: ChemPol S.A. selling to Hurtownia Bracia Nowak, Delikatesy Centrum and Max-Bud.

export const SALES_MANAGER = 'Marek Wiśniewski';

const DAY = 86_400_000;
const ago = (days: number) => new Date(Date.now() - days * DAY).toISOString();

export const INITIAL_PRICE_LISTS = (): PriceList[] => [
  {
    id: 'pl-hurt-mazowsze',
    name: 'Hurt Mazowsze',
    buyers: ['Hurtownia Bracia Nowak', 'Max-Bud sp. z o.o.'],
    validFrom: '2026-11-01',
    validTo: '2027-01-31',
    draft: false,
    items: [
      { offerId: 'off-fs-23-500', netPrice: '16.80' },
      { offerId: 'off-cp-pro-5', netPrice: '37.00' },
      { offerId: 'off-kk-640', netPrice: '4.80' },
      { offerId: 'off-no-50', netPrice: '0.41' },
    ],
  },
  {
    id: 'pl-delikatesy',
    name: 'Delikatesy — sieć',
    buyers: ['Delikatesy Centrum'],
    validFrom: '2026-10-01',
    validTo: '2026-12-31',
    draft: false,
    items: [
      { offerId: 'off-cp-pro-5', netPrice: '37.40' },
      { offerId: 'off-fs-20-500', netPrice: '15.90' },
    ],
  },
  {
    id: 'pl-q1-2027',
    name: 'Q1 2027 (szkic)',
    buyers: [],
    validFrom: '2027-01-01',
    validTo: null,
    draft: true,
    items: [
      { offerId: 'off-fs-23-500', netPrice: '17.00' },
      { offerId: 'off-fs-20-500', netPrice: '16.10' },
      { offerId: 'off-cp-pro-5', netPrice: '38.00' },
      { offerId: 'off-tp-48-66', netPrice: '2.62' },
      { offerId: 'off-kk-640', netPrice: '4.90' },
    ],
  },
];
export const priceListFixtures = createFixtureCollection<PriceList>(INITIAL_PRICE_LISTS);

export const INITIAL_MARKUP_RULES = (): MarkupRule[] => [
  { id: 'mr-chemia', scope: 'category', target: 'Chemia', markupPct: 25, minMarginPct: 8, rounding: '0.10', exampleCost: '14.80' },
  { id: 'mr-fs-23', scope: 'product', target: 'off-fs-23-500', markupPct: 18, minMarginPct: 5, rounding: '0.10', exampleCost: '12.90' },
  { id: 'mr-default', scope: 'all', target: null, markupPct: 20, minMarginPct: 5, rounding: '0.05', exampleCost: '2.05' },
];
export const markupRuleFixtures = createFixtureCollection<MarkupRule>(INITIAL_MARKUP_RULES);

export const INITIAL_CONTRACTS = (): PriceContract[] => [
  {
    id: 'UM/2026/04',
    number: 'UM/2026/04',
    buyer: 'Hurtownia Bracia Nowak',
    lines: [
      { offerId: 'off-fs-23-500', netPrice: '16.50', minQty: 400 },
      { offerId: 'off-cp-pro-5', netPrice: '36.90', minQty: 120 },
    ],
    validFrom: '2026-11-01',
    validTo: '2027-03-31',
    ended: false,
    history: [
      { at: '2026-11-05T10:12:00.000Z', by: SALES_MANAGER, event: 'lineAdded', subject: 'Środek czyszczący ChemPol Pro 5 l' },
      { at: '2026-10-28T13:40:00.000Z', by: SALES_MANAGER, event: 'created' },
    ],
  },
  {
    id: 'UM/2026/05',
    number: 'UM/2026/05',
    buyer: 'Max-Bud sp. z o.o.',
    lines: [{ offerId: 'off-kk-640', netPrice: '4.40', minQty: 1000 }],
    validFrom: '2026-12-01',
    validTo: '2027-02-28',
    ended: false,
    history: [{ at: '2026-11-18T09:05:00.000Z', by: SALES_MANAGER, event: 'created' }],
  },
];
export const contractFixtures = createFixtureCollection<PriceContract>(INITIAL_CONTRACTS);

/** Offer extras that are not part of the offers list (price mode, override, history, stock, packaging). */
export interface OfferPricingState {
  offerId: string;
  mode: PriceMode;
  override: OfferMarginOverride | null;
  history: PriceHistoryEntry[];
  stock: OfferWarehouseStock[];
  leadTimeDays: number;
  packaging: OfferPackaging;
}

export const offerPricingFixtures = createFixtureCollection<OfferPricingState>(() => [
  {
    offerId: 'off-fs-23-500',
    mode: 'rule',
    override: null,
    history: [
      { at: ago(2), netPrice: '17.20', source: 'MARKUP_RULE', by: SALES_MANAGER, event: 'rule' },
      { at: ago(16), netPrice: '17.40', source: 'MANUAL', by: SALES_MANAGER, event: 'manual' },
      { at: ago(48), netPrice: '17.90', source: 'MANUAL', by: SALES_MANAGER, event: 'created' },
    ],
    stock: [
      { code: 'SZC1', name: 'Magazyn Szczecin', available: 900, reserved: 400 },
      { code: 'WAW1', name: 'Magazyn Warszawa', available: 380, reserved: 0 },
    ],
    leadTimeDays: 2,
    packaging: { unitsPerCarton: 6, cartonsPerPallet: 40, grossWeightKg: '2.45', dimensionsMm: '500 × 100 × 100' },
  },
]);

/** Defaults for offers without stored extras. */
export function defaultPricingState(offerId: string, netPrice: string, available: number, source: PriceMode): OfferPricingState {
  return {
    offerId,
    mode: source,
    override: null,
    history: [{ at: ago(30), netPrice, source: source === 'rule' ? 'MARKUP_RULE' : 'MANUAL', by: SALES_MANAGER, event: 'created' }],
    stock: [{ code: 'SZC1', name: 'Magazyn Szczecin', available, reserved: 0 }],
    leadTimeDays: 2,
    packaging: { unitsPerCarton: 1, cartonsPerPallet: 60, grossWeightKg: '1.00', dimensionsMm: '300 × 200 × 200' },
  };
}
