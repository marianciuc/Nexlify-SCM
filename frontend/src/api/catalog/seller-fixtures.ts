import { onFixtureEvents } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';

import type {
  CatalogProduct,
  NewProductDraft,
  ProductProposal,
  SellerOffer,
  SellerOfferSummary,
  SellerWarehouse,
} from './seller-types';

// TODO(api): seller catalog demo set (Figma PF-03, ChemPol S.A.). Dates are relative to "now" so TTLs stay live.
const DAY = 86_400_000;
const at = (days: number, hours = 0) => new Date(Date.now() + days * DAY + hours * 3_600_000).toISOString();

const FOIL_ATTRS_23 = { thickness: '23 µm', width: '500 mm', rollWeight: '2,4 kg', stretch: '300 %' };
const FOIL_ATTRS_20 = { thickness: '20 µm', width: '500 mm', rollWeight: '2,2 kg', stretch: '300 %' };

function offer(partial: Partial<SellerOffer> & Pick<SellerOffer, 'id' | 'productName' | 'gtin' | 'sku' | 'netPrice' | 'unitCost' | 'marginPct'>): SellerOffer {
  return {
    masterProductId: `mp-${partial.id.replace(/^off-/, '')}`,
    category: 'Opakowania › Folie',
    unit: 'szt.',
    available: 0,
    status: 'ACTIVE',
    masterStatus: 'ACTIVE',
    provisionalUntil: null,
    priceSource: 'MANUAL',
    tiers: [{ minQty: 1, unitPrice: partial.netPrice }],
    moq: 1,
    multiple: 1,
    batchPolicy: 'FIFO',
    warehouseIds: ['wh-szc1'],
    attributes: {},
    reservations: { orders: 0, quantity: 0 },
    updatedAt: at(-1),
    ...partial,
  };
}

export const INITIAL_SELLER_OFFERS = (): SellerOffer[] => [
  offer({
    id: 'off-cp-pro-5',
    masterProductId: 'mp-cp-pro-5',
    productName: 'Środek czyszczący ChemPol Pro 5 l',
    gtin: '5907712000418',
    sku: 'CP-PRO-5',
    category: 'Chemia › Środki czyszczące',
    netPrice: '38.50',
    unitCost: '29.22',
    marginPct: 24.1,
    available: 1140,
    priceSource: 'PRICE_LIST',
    batchPolicy: 'FEFO',
    updatedAt: at(-1, -2),
  }),
  offer({
    id: 'off-fs-23-500',
    masterProductId: 'mp-fs-23-500',
    productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    gtin: '5901234123457',
    sku: 'FS-23-500',
    netPrice: '17.20',
    unitCost: '14.00',
    marginPct: 18.6,
    available: 1280,
    priceSource: 'MARKUP_RULE',
    // Quantity tiers shown on SCR-203 / edited in DLG-201 (W3-seller).
    tiers: [
      { minQty: 1, unitPrice: '17.20' },
      { minQty: 200, unitPrice: '16.90' },
      { minQty: 400, unitPrice: '16.60' },
    ],
    attributes: FOIL_ATTRS_23,
    updatedAt: at(-1, -3),
  }),
  offer({
    id: 'off-tp-48-66',
    masterProductId: 'mp-tp-48-66',
    productName: 'Taśma pakowa 48 mm × 66 m, brązowa',
    gtin: '5901234567012',
    sku: 'TP-48-66',
    category: 'Opakowania › Taśmy',
    netPrice: '2.65',
    unitCost: '2.44',
    marginPct: 7.9,
    available: 4500,
    updatedAt: at(-1, -4),
  }),
  offer({
    id: 'off-cp-fl-5',
    masterProductId: 'mp-cp-fl-5',
    productName: 'Środek do mycia podłóg ChemPol 5 l',
    gtin: '5907712000470',
    sku: 'CP-FL-5',
    category: 'Chemia › Środki czyszczące',
    netPrice: '29.90',
    unitCost: '28.97',
    marginPct: 3.1,
    available: 0,
    status: 'PAUSED',
    batchPolicy: 'FEFO',
    updatedAt: at(-2),
  }),
  offer({
    id: 'off-kk-640',
    masterProductId: 'mp-kk-640',
    productName: 'Karton klapowy 600×400×400 mm, 5W',
    gtin: '5901234567114',
    sku: 'KK-640-5W',
    category: 'Opakowania › Kartony',
    netPrice: '4.95',
    unitCost: '4.36',
    marginPct: 12.0,
    available: 900,
    reservations: { orders: 2, quantity: 150 },
    updatedAt: at(-3),
  }),
  offer({
    id: 'off-no-50',
    masterProductId: 'mp-no-50',
    productName: 'Narożniki kartonowe 50×50 mm',
    gtin: '5901234567206',
    sku: 'NO-50-1000',
    category: 'Opakowania › Zabezpieczenia',
    netPrice: '0.42',
    unitCost: '0.38',
    marginPct: 9.5,
    available: 12000,
    priceSource: 'PRICE_LIST',
    updatedAt: at(-4),
  }),
  offer({
    id: 'off-fs-20-500',
    masterProductId: 'mp-fs-20-500',
    productName: 'Folia stretch 20 µm, 500 mm, 2,2 kg',
    gtin: '5901234123440',
    sku: 'FS-20-500',
    netPrice: '16.40',
    unitCost: '13.78',
    marginPct: 16.0,
    available: 2100,
    priceSource: 'MARKUP_RULE',
    attributes: FOIL_ATTRS_20,
    updatedAt: at(-5),
  }),
];

export const sellerOfferFixtures = createFixtureCollection<SellerOffer>(INITIAL_SELLER_OFFERS);

/** KPI strip of SCR-202 — the demo company has 128 active offers in 9 categories (one page is listed). */
export const INITIAL_SELLER_OFFER_SUMMARY: SellerOfferSummary = { activeTotal: 128, categories: 9, lowMargin: 6, outOfStock: 3 };
export const sellerOfferSummaryFixtures = createFixtureCollection<SellerOfferSummary>(() => [INITIAL_SELLER_OFFER_SUMMARY]);

function product(partial: Partial<CatalogProduct> & Pick<CatalogProduct, 'id' | 'name' | 'gtin'>): CatalogProduct {
  return {
    brand: 'ChemPol',
    category: 'Chemia › Środki czyszczące',
    unit: 'szt.',
    pallet: '60 szt. · 680 kg',
    sellers: 1,
    fromPrice: null,
    status: 'ACTIVE',
    verified: true,
    attributes: {},
    ...partial,
  };
}

export const INITIAL_CATALOG_PRODUCTS = (): CatalogProduct[] => [
  product({
    id: 'mp-cp-pro-5',
    name: 'Środek czyszczący ChemPol Pro 5 l',
    gtin: '5907712000418',
    unit: 'szt. (kanister 5 l)',
    pallet: '120 szt. · 640 kg',
    sellers: 6,
    fromPrice: '36.90',
    attributes: { capacity: '5 l', ph: '12,5' },
  }),
  product({
    id: 'mp-cp-pro-1',
    name: 'ChemPol Odtłuszczacz Pro 1 l',
    gtin: '5907712000401',
    unit: 'szt. (butelka 1 l)',
    pallet: '480 szt. · 560 kg',
    sellers: 2,
    fromPrice: '11.40',
    attributes: { capacity: '1 l' },
  }),
  product({
    id: 'mp-fs-23-450',
    name: 'Folia stretch 23 µm, 450 mm, 2,2 kg',
    brand: 'Folmax',
    gtin: '5901234123464',
    category: 'Opakowania › Folie',
    unit: 'rolka',
    pallet: '90 rolek · 210 kg',
    sellers: 3,
    fromPrice: '16.10',
    attributes: { thickness: '23 µm', width: '450 mm', rollWeight: '2,2 kg' },
  }),
  product({
    id: 'mp-fs-23-500',
    name: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    brand: 'Folmax',
    gtin: '5901234123457',
    category: 'Opakowania › Folie',
    unit: 'rolka',
    pallet: '90 rolek · 230 kg',
    sellers: 5,
    fromPrice: '16.90',
    attributes: FOIL_ATTRS_23,
  }),
  product({
    id: 'mp-rk-nitryl-l',
    name: 'Rękawice nitrylowe L, 100 szt.',
    brand: 'MedGlove',
    gtin: '5906660102248',
    category: 'BHP › Rękawice',
    unit: 'opak.',
    pallet: '200 opak. · 140 kg',
    sellers: 4,
    fromPrice: '18.90',
  }),
];

export const catalogProductFixtures = createFixtureCollection<CatalogProduct>(INITIAL_CATALOG_PRODUCTS);

/** Demo similarity scores (moderation engine); other pairs fall back to a token overlap score. */
export const DEMO_SIMILARITY: Record<string, Record<string, number>> = {
  '5907712000425': { 'mp-cp-pro-5': 0.78, 'mp-cp-pro-1': 0.71 },
};

export const SELLER_WAREHOUSES: SellerWarehouse[] = [{ id: 'wh-szc1', code: 'SZC1', name: 'Magazyn Szczecin' }];

/** PF-03 demo product "ChemPol Odtłuszczacz przemysłowy Pro 10 l" — prefills the wizard in fixture mode. */
export const DEMO_PROPOSAL_DRAFT = (): NewProductDraft => ({
  mode: 'proposal',
  masterProduct: null,
  product: {
    name: 'ChemPol Odtłuszczacz przemysłowy Pro 10 l',
    brand: 'ChemPol',
    gtin: '5907712000425',
    category: 'Chemia › Środki czyszczące',
    unit: 'szt. (kanister 10 l)',
    attributes: { capacity: '10', ph: '12,5', adrClass: 'none', sds: 'attached' },
    grossWeightKg: '11,2',
    dimensionsMm: '290 × 190 × 330',
    perPallet: 60,
    photos: [{ id: 'ph-1', name: 'odtluszczacz_pro10_front.jpg', size: 1_887_437 }],
  },
  offer: { sku: 'CP-PRO-10', batchPolicy: 'FEFO', moq: 1, multiple: 1, warehouseId: 'wh-szc1' },
  price: {
    mode: 'manual',
    netPrice: '71.90',
    unitCost: '55.80',
    markupPct: '28',
    tiers: [
      { minQty: 1, unitPrice: '71.90' },
      { minQty: 24, unitPrice: '69.90' },
      { minQty: 96, unitPrice: '67.20' },
    ],
  },
  stock: { later: false, warehouseId: 'wh-szc1', quantity: 360, batch: 'C-2611-10', expiry: '2028-11-30', location: 'C-12-1' },
  bestSimilarity: 0.78,
});

function proposalDraft(name: string, gtin: string): NewProductDraft {
  const base = DEMO_PROPOSAL_DRAFT();
  return {
    ...base,
    product: { ...base.product, name, gtin, unit: 'szt. (butelka 750 ml)', attributes: { ...base.product.attributes, capacity: '0,75', sds: 'missing' }, photos: [] },
    offer: { ...base.offer, sku: 'CP-SZ-750' },
    price: { ...base.price, netPrice: '9.90', unitCost: '7.40', tiers: [{ minQty: 1, unitPrice: '9.90' }] },
    stock: { ...base.stock, quantity: 0, later: true },
    bestSimilarity: 0.42,
  };
}

export const INITIAL_PROPOSALS = (): ProductProposal[] => [
  {
    id: 'prop-rk-nitryl',
    productName: 'Rękawice nitrylowe L, 100 szt.',
    gtin: '5906660102248',
    status: 'LINKED',
    submittedAt: at(-12),
    expiresAt: null,
    linkedProductName: 'Rękawice nitrylowe L, 100 szt.',
    rejectReason: null,
    draft: null,
    history: [
      { at: at(-12), event: 'submitted' },
      { at: at(-11), event: 'review' },
      { at: at(-10), event: 'linked', note: 'Rękawice nitrylowe L, 100 szt.' },
    ],
  },
  {
    id: 'prop-plyn-szyby',
    productName: 'Płyn do szyb ChemPol 750 ml',
    gtin: '5907712000333',
    status: 'REJECTED',
    submittedAt: at(-16),
    expiresAt: null,
    linkedProductName: null,
    rejectReason: 'brak karty charakterystyki',
    draft: proposalDraft('Płyn do szyb ChemPol 750 ml', '5907712000333'),
    history: [
      { at: at(-16), event: 'submitted' },
      { at: at(-16), event: 'provisional' },
      { at: at(-14), event: 'rejected', note: 'brak karty charakterystyki' },
    ],
  },
  {
    id: 'prop-tasma-biala',
    productName: 'Taśma pakowa 48 mm × 66 m, biała',
    gtin: '5901234567029',
    status: 'APPROVED',
    submittedAt: at(-21),
    expiresAt: null,
    linkedProductName: null,
    rejectReason: null,
    draft: null,
    history: [
      { at: at(-21), event: 'submitted' },
      { at: at(-21), event: 'provisional' },
      { at: at(-19), event: 'approved' },
    ],
  },
];

export const proposalFixtures = createFixtureCollection<ProductProposal>(INITIAL_PROPOSALS);

// Moderator's decision (DLG-701 / DLG-702 / DLG-703) → SCR-212 row and the offer on SCR-202 (api/fixture-bridge).
onFixtureEvents({
  'proposal.decided': (e) => {
    const event = { APPROVED: 'approved', LINKED: 'linked', REJECTED: 'rejected' } as const;
    proposalFixtures.update(
      (p) => p.id === e.sellerProposalId,
      (p) => ({
        ...p,
        status: e.decision,
        expiresAt: null,
        linkedProductName: e.decision === 'LINKED' ? e.productName : null,
        rejectReason: e.decision === 'REJECTED' ? e.rejectReason : null,
        history: [
          ...p.history,
          {
            at: e.decidedAt,
            event: event[e.decision],
            note: e.decision === 'LINKED' ? (e.productName ?? undefined) : e.decision === 'REJECTED' ? (e.rejectReason ?? undefined) : undefined,
          },
        ],
      }),
    );
    sellerOfferFixtures.update(
      (o) => o.id === e.offerId,
      (o) =>
        e.decision === 'REJECTED'
          ? // A rejected provisional product leaves the sale; the offer waits for a corrected resubmission.
            { ...o, status: o.status === 'ACTIVE' ? 'PAUSED' : o.status, updatedAt: e.decidedAt }
          : {
              ...o,
              masterStatus: 'ACTIVE',
              provisionalUntil: null,
              status: o.status === 'DRAFT' ? 'ACTIVE' : o.status,
              productName: e.productName ?? o.productName,
              masterProductId: e.linkedProductId ?? o.masterProductId,
              updatedAt: e.decidedAt,
            },
    );
  },
});
