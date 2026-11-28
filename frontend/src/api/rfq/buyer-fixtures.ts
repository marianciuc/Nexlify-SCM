import { DEMO_SELLERS, masterProductsFixtures } from '@/api/catalog/offers-fixtures';
import { activeOffers, lowestOfferPrice, unitPriceFor } from '@/api/catalog/offers-pricing';
import type { MasterProduct } from '@/api/catalog/offers-types';
import { sellerOfferFixtures } from '@/api/catalog/seller-fixtures';
import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureId } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { BUYER_COMPANY, createAwardOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures, reserveSubmitted } from '@/api/orders/purchase-fixtures';
import type { PurchaseOrder, PurchaseOrderLine } from '@/api/orders/purchase-types';

import {
  awardable,
  awardPlanIssues,
  bestWhole,
  bidDeliveryCents,
  bidLineFor,
  DEFAULT_WEIGHTS,
  defaultPlan,
  lineBidCount,
  MIN_SELLER_RELIABILITY,
  planSummary,
  targetTotal,
  weightsValid,
} from './buyer-math';
import type {
  AwardPlanLine,
  AwardRfqPayload,
  BuyerBid,
  BuyerBidDelivery,
  BuyerBidLine,
  BuyerCounter,
  BuyerRfq,
  BuyerRfqLine,
  BuyerRfqParams,
  BuyerRfqQuestion,
  BuyerRfqStatus,
  BuyerRfqSummary,
  CancelRfqPayload,
  DeliveryRequoteRow,
  RfqEvaluationPatch,
  RfqSellerCandidate,
  SaveRfqDraftPayload,
  SendCounterPayload,
} from './buyer-types';
import { COUNTER_OTHER_LINES, counterOfferFixtures, DELIVERY_QUOTES, SELLER_COMPANY_NAME, sellerBidFixtures, sellerRfqFixtures } from './seller-fixtures';
import { fromCents, toCents } from './seller-math';
import type { BidStatus, CounterOffer, SellerBid, SellerRfq } from './seller-types';

// TODO(api): buyer-side RFQ endpoints (REQ-046) are not exposed by the gateway yet. The buyer store shares
// the published request, the questions, ChemPol's bid and the counter-offer with the seller fixtures
// (`seller-fixtures.ts`), so both workspaces show the same PF-02 story. Bids of the other sellers
// (PakSerwis, Folmax — no demo login) live here.

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const at = (ms: number) => new Date(Date.now() + ms).toISOString();

export const CHEMPOL_ID = DEMO_SELLERS.chempol.id;
const PAKSERWIS_ID = DEMO_SELLERS.pakserwis.id;
const FOLMAX_ID = DEMO_SELLERS.folmax.id;

const error = (status: number, code: string, detail = code) => new ApiError({ status, code, detail, correlationId: fixtureId('corr') });

// ---------- Seller directory (SCR-116) ----------

interface SellerStats {
  onTimePct: number;
  claimsPct: number;
  leadTimeDays: number;
}

const SELLER_STATS: Record<string, SellerStats> = {
  [CHEMPOL_ID]: { onTimePct: 97, claimsPct: 0.8, leadTimeDays: 3 },
  [PAKSERWIS_ID]: { onTimePct: 95, claimsPct: 1.2, leadTimeDays: 4 },
  [FOLMAX_ID]: { onTimePct: 89, claimsPct: 2.9, leadTimeDays: 5 },
};

const catalogProductsOf = (sellerId: string) =>
  masterProductsFixtures
    .all()
    .filter((p) => p.offers.some((o) => o.seller.id === sellerId && o.status === 'ACTIVE'))
    .map((p) => p.id);

export function rfqSellerCandidates(): RfqSellerCandidate[] {
  const { chempol, pakserwis, folmax } = DEMO_SELLERS;
  const withCatalog = (ids: string[], sellerId: string) => [...new Set([...ids, ...catalogProductsOf(sellerId)])];
  return [
    {
      id: chempol.id,
      name: chempol.name,
      city: chempol.city,
      nip: chempol.nip,
      reliability: chempol.score,
      categories: ['Opakowania', 'Chemia'],
      productIds: withCatalog(['folia-stretch-23', 'tasma-pakowa-48', 'karton-klapowy-600'], chempol.id),
      quotesDescriptive: false,
    },
    {
      id: pakserwis.id,
      name: pakserwis.name,
      city: pakserwis.city,
      nip: null,
      reliability: pakserwis.score,
      categories: ['Opakowania'],
      productIds: withCatalog(['folia-stretch-23', 'tasma-pakowa-48', 'karton-klapowy-600'], pakserwis.id),
      quotesDescriptive: true,
    },
    {
      id: folmax.id,
      name: folmax.name,
      city: folmax.city,
      nip: null,
      reliability: folmax.score,
      categories: ['Folie'],
      productIds: withCatalog(['folia-stretch-23'], folmax.id).filter((id) => id.startsWith('folia')),
      quotesDescriptive: false,
    },
    {
      id: 'seller-kartonex',
      name: 'Kartonex sp. z o.o.',
      city: 'Gdańsk',
      nip: null,
      reliability: 38,
      categories: ['Kartony'],
      productIds: ['karton-klapowy-600'],
      quotesDescriptive: false,
    },
  ];
}

/** Sellers notified per top-level category ("14 sprzedawców z kategorii"). */
const CATEGORY_REACH: Record<string, number> = { Opakowania: 14, 'Chemia profesjonalna': 9, BHP: 6 };
const PUBLIC_REACH = 37;

export function rfqReach(scope: BuyerRfqParams['scope'], lines: ReadonlyArray<Pick<BuyerRfqLine, 'category'>>, invited: ReadonlyArray<string>): number {
  if (scope === 'INVITED') return invited.length;
  if (scope === 'PUBLIC') return PUBLIC_REACH;
  const categories = [...new Set(lines.map((l) => topCategory(l.category)))];
  return Math.max(invited.length, categories.reduce((sum, c) => sum + (CATEGORY_REACH[c] ?? 5), 0));
}

export const topCategory = (category: string): string => category.split('›')[0]!.trim();

// ---------- Lines ----------

/** Catalog snapshot of a product for a request line ("4 oferty · najlepsza 17,20 zł"). */
export function marketOf(product: MasterProduct): { offers: number; best: string | null } {
  const offers = activeOffers(product);
  const best = offers.length ? fromCents(Math.min(...offers.map((o) => toCents(lowestOfferPrice(o))))) : null;
  return { offers: offers.length, best };
}

export function catalogLine(product: MasterProduct, quantity: number, targetPrice: string | null, id = fixtureId('ln')): BuyerRfqLine {
  return {
    id,
    name: product.name,
    source: 'CATALOG',
    masterProductId: product.id,
    gtin: product.gtin,
    specification: '',
    category: product.categoryPath.join(' › '),
    unit: 'szt.',
    quantity,
    targetPrice,
    market: marketOf(product),
  };
}

const pf02Lines = (ids: [string, string, string, string]): BuyerRfqLine[] => [
  {
    id: ids[0],
    name: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    source: 'CATALOG',
    masterProductId: 'folia-stretch-23',
    gtin: '5901234123457',
    specification: '',
    category: 'Opakowania › Folie',
    unit: 'szt.',
    quantity: 400,
    targetPrice: '16.90',
    market: { offers: 4, best: '17.20' },
  },
  {
    id: ids[1],
    name: 'Taśma pakowa 48 mm × 66 m, brązowa',
    source: 'CATALOG',
    masterProductId: 'tasma-pakowa-48',
    gtin: '5901234567012',
    specification: '',
    category: 'Opakowania › Taśmy',
    unit: 'szt.',
    quantity: 720,
    targetPrice: '2.40',
    market: { offers: 6, best: '2.50' },
  },
  {
    id: ids[2],
    name: 'Karton klapowy 600×400×400 mm, 5W',
    source: 'CATALOG',
    masterProductId: 'karton-klapowy-600',
    gtin: '5905513002217',
    specification: '',
    category: 'Opakowania › Kartony',
    unit: 'szt.',
    quantity: 600,
    targetPrice: '4.70',
    market: { offers: 3, best: '4.85' },
  },
  {
    id: ids[3],
    name: 'Narożniki kartonowe 50×50 mm, dł. 1 m',
    source: 'DESCRIPTIVE',
    masterProductId: null,
    gtin: null,
    specification: 'Tektura 5 mm, ramię 50 mm, długość 1000 mm; pakowane po 100 szt.',
    category: 'Opakowania › Zabezpieczenia',
    unit: 'szt.',
    quantity: 3000,
    targetPrice: '0.40',
    market: null,
  },
];

const DEFAULT_PARAMS = (): BuyerRfqParams => ({
  title: '',
  deadline: null,
  currency: 'PLN',
  scope: 'CATEGORIES',
  targetPriceVisible: false,
  partialQuantities: true,
  substitutesAllowed: true,
  awardPerLine: true,
  earlyAward: false,
});

/** Empty draft of the wizard (SCR-114). */
export const emptyRfqDraft = (): SaveRfqDraftPayload => ({ params: DEFAULT_PARAMS(), lines: [], invitedSellerIds: [] });

/** PF-02 demo draft (`?scenario=pf02` prefills the wizard like the Figma frames). */
export function pf02RfqDraft(): SaveRfqDraftPayload {
  const deadline = new Date(Date.now() + 3 * DAY);
  deadline.setHours(12, 0, 0, 0);
  return {
    params: { ...DEFAULT_PARAMS(), title: 'Opakowania na grudzień 2026', deadline: deadline.toISOString() },
    lines: pf02Lines([fixtureId('ln'), fixtureId('ln'), fixtureId('ln'), fixtureId('ln')]),
    invitedSellerIds: [CHEMPOL_ID, PAKSERWIS_ID],
  };
}

// ---------- Bids of sellers without a demo login ----------

const delivery = (pallets: number, distanceKm: number, transport: string, fuelSurcharge: string, windowFee: string, total: string, parts?: Pick<BuyerBidDelivery, 'base' | 'perLine'>): BuyerBidDelivery => ({
  pallets,
  distanceKm,
  transport,
  fuelSurchargePct: 9,
  fuelSurcharge,
  window: '8:00–12:00',
  windowFee,
  total,
  ...parts,
});

function externalBid(rfqId: string, sellerId: string, lines: BuyerBidLine[], deliveryQuote: BuyerBidDelivery, submittedAt: string, validUntil: string | null, extra: Partial<BuyerBid> = {}): BuyerBid {
  const seller = rfqSellerCandidates().find((s) => s.id === sellerId);
  const stats = SELLER_STATS[sellerId] ?? { onTimePct: 90, claimsPct: 2, leadTimeDays: 5 };
  return {
    id: `bid-${rfqId}-${sellerId}`,
    rfqId,
    sellerId,
    sellerName: seller?.name ?? sellerId,
    sellerCity: seller?.city ?? '',
    reliability: seller?.reliability ?? 70,
    ...stats,
    submittedAt,
    validUntil,
    status: 'SUBMITTED',
    lines,
    delivery: deliveryQuote,
    expired: false,
    blocked: false,
    ...extra,
  };
}

const bl = (rfqLineId: string, unitPrice: string, quantity: number, extra: Partial<BuyerBidLine> = {}): BuyerBidLine => ({
  rfqLineId,
  unitPrice,
  quantity,
  substitute: null,
  proposedProduct: null,
  ...extra,
});

const FOLMAX_SUBSTITUTE = { name: 'folia 20 µm', reason: 'ta sama wytrzymałość, mniej plastiku' };
const PAKSERWIS_CORNER = { id: 'narozniki-ochronne-50', name: 'Narożnik ochronny 50×50×1000 mm' };

/** PF-02 bids of PakSerwis (full, 13 192,00 zł landed) and Folmax (foil only, 20 µm substitute, 6 900,00 zł). */
function pf02ExternalBids(rfqId: string, ids: string[], submittedAt: [string, string], validUntil: string): BuyerBid[] {
  const [folia, tasma, karton, narozniki] = ids as [string, string, string, string];
  return [
    externalBid(
      rfqId,
      PAKSERWIS_ID,
      [bl(folia, '17.40', 400), bl(tasma, '2.35', 720), bl(karton, '4.55', 600), bl(narozniki, '0.39', 3000, { proposedProduct: PAKSERWIS_CORNER })],
      delivery(4, 310, '520.00', '46.80', '73.20', '640.00', { base: '336.00', perLine: { [folia]: '152.00', [tasma]: '40.00', [karton]: '80.00', [narozniki]: '32.00' } }),
      submittedAt[0],
      validUntil,
    ),
    externalBid(rfqId, FOLMAX_ID, [bl(folia, '16.60', 400, { substitute: FOLMAX_SUBSTITUTE })], delivery(2, 137, '198.00', '17.82', '44.18', '260.00'), submittedAt[1], validUntil),
  ];
}

/**
 * Bids that arrive after publication from sellers without a demo login (fixture simulation of the market).
 * A request with the PF-02 lines gets the PF-02 numbers; anything else is priced from the catalog offers.
 */
function simulateExternalBids(rfq: BuyerRfq): BuyerBid[] {
  const reach = (sellerId: string) => rfq.scope !== 'INVITED' || rfq.invitedSellerIds.includes(sellerId);
  const validUntil = at((rfq.deadline ? new Date(rfq.deadline).getTime() - Date.now() : 3 * DAY) + 7 * DAY);
  const byProduct = (id: string) => rfq.lines.find((l) => l.masterProductId === id);
  const descriptive = rfq.lines.filter((l) => l.source === 'DESCRIPTIVE');
  const pf02 = [byProduct('folia-stretch-23'), byProduct('tasma-pakowa-48'), byProduct('karton-klapowy-600'), descriptive[0]];
  const isPf02 =
    rfq.lines.length === 4 && pf02.every(Boolean) && pf02.map((l) => l!.quantity).join() === '400,720,600,3000' && pf02[3]!.targetPrice === '0.40';
  if (isPf02) {
    return pf02ExternalBids(rfq.id, pf02.map((l) => l!.id), [at(0), at(0)], validUntil).filter((b) => reach(b.sellerId));
  }
  const bids: BuyerBid[] = [];
  for (const sellerId of [PAKSERWIS_ID, FOLMAX_ID]) {
    if (!reach(sellerId)) continue;
    const lines: BuyerBidLine[] = [];
    for (const line of rfq.lines) {
      if (line.masterProductId) {
        const offer = masterProductsFixtures.find((p) => p.id === line.masterProductId)?.offers.find((o) => o.seller.id === sellerId && o.status === 'ACTIVE');
        if (offer) lines.push(bl(line.id, unitPriceFor(offer, line.quantity), line.quantity));
      } else if (sellerId === PAKSERWIS_ID && line.targetPrice) {
        const price = Math.max(1, Math.round(toCents(line.targetPrice) * 0.975));
        lines.push(bl(line.id, fromCents(price), line.quantity, { proposedProduct: { id: `prop-${line.id}`, name: line.name } }));
      }
    }
    if (!lines.length) continue;
    const goods = lines.reduce((sum, l) => sum + toCents(l.unitPrice) * l.quantity, 0);
    const total = Math.round((18_000 + goods * 0.035) / 100) * 100;
    bids.push(externalBid(rfq.id, sellerId, lines, delivery(Math.max(1, Math.ceil(goods / 400_000)), sellerId === PAKSERWIS_ID ? 310 : 137, fromCents(Math.round(total * 0.82)), fromCents(Math.round(total * 0.07)), fromCents(total - Math.round(total * 0.82) - Math.round(total * 0.07)), fromCents(total)), at(0), validUntil));
  }
  return bids;
}

// ---------- Seeds ----------

const base = (init: Pick<BuyerRfq, 'id' | 'number' | 'title' | 'status' | 'lines'> & Partial<BuyerRfq>): BuyerRfq => ({
  ...DEFAULT_PARAMS(),
  deadline: null,
  createdAt: at(-10 * DAY),
  publishedAt: null,
  category: topCategory(init.lines[0]?.category ?? 'Opakowania'),
  deliveryLocationId: DELIVERY_LOCATIONS[0]!.id,
  deliveryBy: at(11 * DAY),
  invitedSellerIds: [],
  reachCount: 14,
  questions: [],
  bids: [],
  counter: null,
  weights: { ...DEFAULT_WEIGHTS },
  shortlist: [],
  mode: 'PerItem',
  plan: null,
  deliveryRequote: null,
  award: null,
  cancel: null,
  ...init,
});

const simpleLine = (id: string, name: string, category: string, quantity: number, targetPrice: string, masterProductId: string | null = null): BuyerRfqLine => ({
  id,
  name,
  source: masterProductId ? 'CATALOG' : 'DESCRIPTIVE',
  masterProductId,
  gtin: null,
  specification: '',
  category,
  unit: 'szt.',
  quantity,
  targetPrice,
  market: null,
});

const otherBid = (rfqId: string, n: number, name: string, city: string, reliability: number, lines: BuyerBidLine[], total: string, daysAgo: number, extra: Partial<BuyerBid> = {}): BuyerBid =>
  externalBid(rfqId, `seller-x${n}`, lines, delivery(1, 120, total, '0.00', '0.00', total), at(-daysAgo * DAY), at(20 * DAY), {
    sellerName: name,
    sellerCity: city,
    reliability,
    ...extra,
  });

export const INITIAL_BUYER_RFQS = (): BuyerRfq[] => {
  const pf02Ids: [string, string, string, string] = ['0018-1', '0018-2', '0018-3', '0018-4'];
  return [
    // Shared with the seller fixtures (ZO-2026-11-0018): status, deadline, questions, ChemPol's bid and counter come from there.
    base({
      id: 'ZO-2026-11-0018',
      number: 'ZO/2026/11/0018',
      title: 'Opakowania na grudzień 2026',
      status: 'PUBLISHED',
      lines: pf02Lines(pf02Ids).map((l, i) => (i === 3 ? { ...l, name: 'Narożniki kartonowe 50×50 mm' } : l)),
      createdAt: at(-4 * DAY - 2 * HOUR),
      publishedAt: at(-3 * DAY - 9 * HOUR),
      invitedSellerIds: [CHEMPOL_ID, PAKSERWIS_ID],
      bids: pf02ExternalBids('ZO-2026-11-0018', pf02Ids, [at(-2 * DAY - 10 * HOUR), at(-2 * DAY - 8 * HOUR)], at(9 * DAY)),
      shortlist: [CHEMPOL_ID],
    }),
    base({
      id: 'ZO-2026-11-0017',
      number: 'ZO/2026/11/0017',
      title: 'Rękawice i chemia — Q1 2027',
      status: 'NEGOTIATING',
      category: 'BHP',
      deadline: at(-3 * DAY),
      createdAt: at(-12 * DAY),
      publishedAt: at(-11 * DAY),
      reachCount: 15,
      lines: [
        simpleLine('0017-1', 'Rękawice nitrylowe M, 100 szt.', 'BHP › Rękawice', 60, '18.50', 'rekawice-nitrylowe-m'),
        simpleLine('0017-2', 'Środek czyszczący ChemPol Pro 5 l', 'Chemia profesjonalna › Środki czyszczące', 30, '36.00', 'srodek-chempol-pro-5l'),
      ],
      bids: [
        otherBid('ZO-2026-11-0017', 1, 'MedHurt sp. z o.o.', 'Kraków', 90, [bl('0017-1', '18.60', 60), bl('0017-2', '36.80', 30)], '90.00', 5),
        otherBid('ZO-2026-11-0017', 2, 'BHP Partner S.A.', 'Wrocław', 84, [bl('0017-1', '18.90', 60), bl('0017-2', '37.50', 30)], '110.00', 5),
        otherBid('ZO-2026-11-0017', 3, 'CleanPro sp. z o.o.', 'Poznań', 79, [bl('0017-2', '35.90', 30)], '95.00', 4),
        otherBid('ZO-2026-11-0017', 4, 'SafeHands sp. z o.o.', 'Łódź', 71, [bl('0017-1', '19.40', 60)], '80.00', 4),
      ],
      counter: {
        id: 'ctr-0017',
        sellerId: 'seller-x1',
        sellerName: 'MedHurt sp. z o.o.',
        status: 'OPEN',
        createdAt: at(-20 * HOUR),
        dueAt: at(28 * HOUR),
        lines: [{ rfqLineId: '0017-2', name: 'Środek czyszczący ChemPol Pro 5 l', offerPrice: '36.80', buyerPrice: '36.00' }],
        comment: '',
      },
    }),
    base({
      id: 'ZO-2026-10-0012',
      number: 'ZO/2026/10/0012',
      title: 'Palety EUR — magazyn Łódź',
      status: 'AWARDED',
      deadline: at(-28 * DAY),
      createdAt: at(-36 * DAY),
      publishedAt: at(-35 * DAY),
      lines: [simpleLine('0012-1', 'Paleta EUR EPAL 1200×800', 'Opakowania › Palety', 100, '58.00', 'paleta-eur-epal')],
      bids: [
        otherBid('ZO-2026-10-0012', 1, 'Paletex sp. z o.o.', 'Łódź', 91, [bl('0012-1', '59.20', 100)], '160.00', 30, { status: 'ACCEPTED' }),
        otherBid('ZO-2026-10-0012', 2, 'DrewPak S.A.', 'Piotrków Trybunalski', 86, [bl('0012-1', '60.10', 100)], '140.00', 30, { status: 'REJECTED' }),
        otherBid('ZO-2026-10-0012', 3, 'EuroPal sp. z o.o.', 'Warszawa', 82, [bl('0012-1', '61.00', 100)], '120.00', 31, { status: 'REJECTED' }),
        otherBid('ZO-2026-10-0012', 4, 'Palety Kowalczyk', 'Zgierz', 77, [bl('0012-1', '61.50', 100)], '95.00', 31, { status: 'REJECTED' }),
        otherBid('ZO-2026-10-0012', 5, 'LogiWood sp. z o.o.', 'Radom', 73, [bl('0012-1', '63.00', 100)], '180.00', 32, { status: 'REJECTED' }),
      ],
      award: {
        at: at(-27 * DAY),
        mode: 'Total',
        orderIds: [],
        totalNet: '6080.00',
        bestWholeNet: '6080.00',
        bestWholeSeller: 'Paletex sp. z o.o.',
        targetNet: '5800.00',
        failedLineIds: [],
      },
    }),
    base({
      id: 'ZO-2026-11-0019',
      number: 'ZO/2026/11/0019',
      title: 'Kartony 5W — próbne zamówienie',
      status: 'DRAFT',
      createdAt: at(-1 * DAY),
      lines: [
        { ...pf02Lines(['0019-1', 'x', 'x', 'x'])[0]!, quantity: 60, targetPrice: null },
        { ...pf02Lines(['x', 'x', '0019-2', 'x'])[2]!, quantity: 200, targetPrice: '4.80' },
      ],
    }),
    base({
      id: 'ZO-2026-09-0007',
      number: 'ZO/2026/09/0007',
      title: 'Folia — zamówienie ramowe',
      status: 'CANCELLED',
      deadline: at(-55 * DAY),
      createdAt: at(-70 * DAY),
      publishedAt: at(-69 * DAY),
      lines: [simpleLine('0007-1', 'Folia stretch 23 µm, 500 mm, 2,4 kg', 'Opakowania › Folie', 2000, '16.50', 'folia-stretch-23')],
      cancel: { reason: 'planChanged', message: '', at: at(-56 * DAY) },
    }),
  ];
};

/** Stored buyer records: private data + bids of sellers without a demo login. Read through `buyerRfqView`. */
export const buyerRfqFixtures = createFixtureCollection<BuyerRfq>(INITIAL_BUYER_RFQS);

/** KPI base outside the listed requests (SCR-113: "Oferty (30 dni) 19 · śr. 3,8 na zapytanie"). */
export const BUYER_RFQ_SUMMARY_BASE = { offers: 7, rfqs: 1, savingsVsTargetPct: -4.2 };

// ---------- Shared view (buyer record + seller fixtures) ----------

const isCounterOpen = (c: { status: string; dueAt: string }) => c.status === 'OPEN' && new Date(c.dueAt).getTime() > Date.now();

function chempolBidOf(rfq: BuyerRfq, bid: SellerBid): BuyerBid | null {
  if (bid.status === 'DRAFT' || bid.status === 'WITHDRAWN') return null;
  const lines = bid.lines
    .filter((l) => !l.skipped && l.quantity > 0)
    .map((l) => {
      const line = rfq.lines.find((x) => x.id === l.rfqLineId);
      const descriptive = line?.source === 'DESCRIPTIVE';
      const offerId = l.substitute?.offerId ?? l.offerId;
      return bl(l.rfqLineId, l.substitute?.unitPrice ?? l.unitPrice, l.quantity, {
        substitute: l.substitute ? { name: l.substitute.name, reason: l.substitute.reason } : null,
        proposedProduct: descriptive && offerId ? { id: offerId, name: l.name } : null,
      });
    });
  if (!lines.length) return null;
  const lead = bid.lines.filter((l) => !l.skipped && l.leadTimeDays > 0).map((l) => l.leadTimeDays);
  const expired = bid.status === 'EXPIRED' || (bid.validUntil ? new Date(bid.validUntil).getTime() <= Date.now() : false);
  return {
    id: bid.id,
    rfqId: rfq.id,
    sellerId: CHEMPOL_ID,
    sellerName: SELLER_COMPANY_NAME,
    sellerCity: DEMO_SELLERS.chempol.city,
    reliability: DEMO_SELLERS.chempol.score,
    onTimePct: SELLER_STATS[CHEMPOL_ID]!.onTimePct,
    claimsPct: SELLER_STATS[CHEMPOL_ID]!.claimsPct,
    leadTimeDays: lead.length ? Math.min(...lead) : SELLER_STATS[CHEMPOL_ID]!.leadTimeDays,
    submittedAt: bid.submittedAt ?? new Date().toISOString(),
    validUntil: bid.validUntil,
    status: bid.status,
    lines,
    delivery: { ...bid.delivery },
    expired,
    blocked: false,
  };
}

const chempolCounterOf = (counter: CounterOffer): BuyerCounter => ({
  id: counter.id,
  sellerId: CHEMPOL_ID,
  sellerName: SELLER_COMPANY_NAME,
  status: counter.status === 'OPEN' && !isCounterOpen(counter) ? 'EXPIRED' : counter.status,
  createdAt: counter.createdAt,
  dueAt: counter.dueAt,
  lines: counter.lines.map((l) => ({ rfqLineId: l.rfqLineId, name: l.name, offerPrice: l.myPrice, buyerPrice: l.buyerPrice })),
  comment: counter.comment,
});

/** `?scenario=` overrides for the S / E frames (fixture mode only). */
function applyScenario(rfq: BuyerRfq): BuyerRfq {
  const scenario = fixtureScenario();
  if (!scenario || rfq.status === 'DRAFT') return rfq;
  switch (scenario) {
    case 'published':
      return { ...rfq, status: 'PUBLISHED', counter: null, deadline: rfq.deadline && new Date(rfq.deadline).getTime() > Date.now() ? rfq.deadline : at(2 * DAY) };
    case 'closed':
      return { ...rfq, status: 'CLOSED', counter: null, deadline: at(-2 * HOUR) };
    case 'negotiating':
      return { ...rfq, status: 'NEGOTIATING' };
    case 'cancelled':
      return { ...rfq, status: 'CANCELLED', cancel: rfq.cancel ?? { reason: 'planChanged', message: '', at: at(-HOUR) } };
    case 'noBids':
      return { ...rfq, status: 'CLOSED', counter: null, deadline: at(-2 * HOUR), bids: [] };
    case 'bidExpired':
      return { ...rfq, bids: rfq.bids.map((b) => (b.sellerId === FOLMAX_ID ? { ...b, expired: true, status: 'EXPIRED' as BidStatus, validUntil: at(-DAY) } : b)) };
    default:
      return rfq;
  }
}

/** Buyer view of a stored record joined with the seller-side fixtures. */
export function buyerRfqView(stored: BuyerRfq): BuyerRfq {
  const shared = stored.status === 'DRAFT' ? undefined : sellerRfqFixtures.find((r) => r.id === stored.id);
  let view: BuyerRfq = stored;
  if (shared) {
    const sellerBid = sellerBidFixtures.find((b) => b.rfqId === stored.id);
    const chempolBid = sellerBid ? chempolBidOf(stored, sellerBid) : null;
    const sellerCounter = counterOfferFixtures
      .all()
      .filter((c) => c.rfqId === stored.id)
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0];
    const counter = sellerCounter ? chempolCounterOf(sellerCounter) : stored.counter;
    const questions: BuyerRfqQuestion[] = shared.questions.map((q) => ({
      id: q.id,
      lineId: q.lineId,
      text: q.text,
      author: q.author || SELLER_COMPANY_NAME,
      askedAt: q.askedAt ?? null,
      answer: q.answer,
      answeredAt: q.answeredAt ?? null,
    }));
    let status: BuyerRfqStatus;
    if (shared.status === 'CANCELLED' || shared.status === 'AWARDED') status = shared.status;
    else if (counter && isCounterOpen(counter)) status = 'NEGOTIATING';
    // A counter-offer exists only after the comparison was opened, so the request stays closed for new bids.
    else if (counter || shared.status === 'CLOSED' || new Date(shared.deadline).getTime() <= Date.now()) status = 'CLOSED';
    else status = 'PUBLISHED';
    view = { ...stored, status, deadline: shared.deadline, questions, counter, bids: chempolBid ? [chempolBid, ...stored.bids] : stored.bids };
  } else if (stored.counter && stored.counter.status === 'OPEN' && !isCounterOpen(stored.counter)) {
    view = { ...stored, counter: { ...stored.counter, status: 'EXPIRED' }, status: stored.status === 'NEGOTIATING' ? 'CLOSED' : stored.status };
  }
  view = applyScenario(view);
  return { ...view, bids: view.bids.map((b) => ({ ...b, expired: b.expired || (b.validUntil ? new Date(b.validUntil).getTime() <= Date.now() : false) })) };
}

export const listBuyerRfqs = (): BuyerRfq[] => buyerRfqFixtures.all().map(buyerRfqView).sort((a, b) => b.createdAt.localeCompare(a.createdAt));

/** Lookup by id (`ZO-2026-11-0018`) or number (`ZO/2026/11/0018`, as used in URLs and breadcrumbs). */
export function findBuyerRfq(idOrNumber: string): BuyerRfq | null {
  const stored = buyerRfqFixtures.find((r) => r.id === idOrNumber || r.number === idOrNumber);
  return stored ? buyerRfqView(stored) : null;
}

const requireRfq = (idOrNumber: string): BuyerRfq => {
  const rfq = findBuyerRfq(idOrNumber);
  if (!rfq) throw error(404, 'NOT_FOUND', 'RFQ not found');
  return rfq;
};

export function buyerRfqSummary(): BuyerRfqSummary {
  const published = listBuyerRfqs().filter((r) => r.status !== 'DRAFT');
  const offers = BUYER_RFQ_SUMMARY_BASE.offers + published.reduce((sum, r) => sum + r.bids.length, 0);
  const rfqs = BUYER_RFQ_SUMMARY_BASE.rfqs + published.length;
  return { offers30d: offers, avgOffersPerRfq: Math.round((offers / rfqs) * 10) / 10, savingsVsTargetPct: BUYER_RFQ_SUMMARY_BASE.savingsVsTargetPct };
}

// ---------- Wizard: draft + publish ----------

function nextRfqNumber(): { id: string; number: string } {
  const now = new Date();
  const prefix = `ZO/${now.getFullYear()}/${String(now.getMonth() + 1).padStart(2, '0')}/`;
  const numbers = [...buyerRfqFixtures.all().map((r) => r.number), ...sellerRfqFixtures.all().map((r) => r.number)].filter((n) => n.startsWith(prefix));
  const max = numbers.reduce((m, n) => Math.max(m, Number(n.slice(-4))), 0);
  const number = `${prefix}${String(max + 1).padStart(4, '0')}`;
  return { id: number.split('/').join('-'), number };
}

/** Server-side draft of the wizard (saved after every step, 82 §3). */
export function saveRfqDraft(payload: SaveRfqDraftPayload): BuyerRfq {
  const existing = payload.id ? buyerRfqFixtures.find((r) => r.id === payload.id) : undefined;
  if (existing && existing.status !== 'DRAFT') throw error(409, 'RFQ_NOT_DRAFT');
  const record: BuyerRfq = {
    ...(existing ?? base({ ...nextRfqNumber(), title: '', status: 'DRAFT', lines: [], createdAt: new Date().toISOString(), deliveryBy: at(11 * DAY) })),
    ...payload.params,
    lines: payload.lines,
    invitedSellerIds: payload.invitedSellerIds,
    category: topCategory(payload.lines[0]?.category ?? 'Opakowania'),
    reachCount: rfqReach(payload.params.scope, payload.lines, payload.invitedSellerIds),
  };
  return buyerRfqFixtures.upsert(record, (r) => r.id);
}

export const MIN_DEADLINE_MS = 24 * HOUR;
export const deadlineTooSoon = (deadline: string | null | undefined): boolean => !deadline || new Date(deadline).getTime() - Date.now() < MIN_DEADLINE_MS;

const normalize = (s: string) => s.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/ł/g, 'l');

/** ChemPol's own offer matching a request line (seller board "Dopasowanie"): by GTIN, then by product name. */
function matchSellerOffer(line: BuyerRfqLine): string | null {
  if (line.source !== 'CATALOG') return null;
  const offers = sellerOfferFixtures.all().filter((o) => o.status === 'ACTIVE');
  const match = offers.find((o) => line.gtin && o.gtin === line.gtin) ?? offers.find((o) => normalize(o.productName) === normalize(line.name));
  return match?.id ?? null;
}

function sellerRfqOf(rfq: BuyerRfq): SellerRfq {
  const location = DELIVERY_LOCATIONS.find((l) => l.id === rfq.deliveryLocationId) ?? DELIVERY_LOCATIONS[0]!;
  return {
    id: rfq.id,
    number: rfq.number,
    title: rfq.title,
    buyerName: BUYER_COMPANY,
    buyerLegalName: `${BUYER_COMPANY} sp. j.`,
    buyerCity: location.city.replace(/^\d{2}-\d{3}\s*/, ''),
    deliveryAddress: `${location.city.replace(/^\d{2}-\d{3}\s*/, '')} (${location.name})`,
    scope: rfq.invitedSellerIds.includes(CHEMPOL_ID) ? 'INVITATION' : rfq.scope === 'PUBLIC' ? 'PUBLIC' : 'CATEGORY',
    status: 'PUBLISHED',
    category: rfq.category,
    deadline: rfq.deadline!,
    currency: rfq.currency,
    partialQuantities: rfq.partialQuantities,
    substitutesAllowed: rfq.substitutesAllowed,
    awardPerLine: rfq.awardPerLine,
    negotiationRounds: 1,
    targetPriceVisible: rfq.targetPriceVisible,
    lines: rfq.lines.map((l) => ({
      id: l.id,
      name: l.name,
      quantity: l.quantity,
      unit: l.unit,
      deliveryBy: rfq.deliveryBy ?? at(11 * DAY),
      descriptive: l.source === 'DESCRIPTIVE',
      matchedOfferId: matchSellerOffer(l),
      targetPrice: rfq.targetPriceVisible ? l.targetPrice : null,
    })),
    questions: [],
  };
}

/** SCR-117 Opublikuj: validates, publishes to the seller board and starts collecting bids. */
export function publishRfq(id: string): BuyerRfq {
  const stored = buyerRfqFixtures.find((r) => r.id === id);
  if (!stored) throw error(404, 'NOT_FOUND');
  if (stored.status !== 'DRAFT') throw error(409, 'RFQ_NOT_DRAFT');
  if (fixtureScenario() === 'notVerified') throw error(403, 'COMPANY_NOT_VERIFIED');
  if (!stored.title.trim() || !stored.lines.length) throw error(422, 'RFQ_INCOMPLETE');
  if (deadlineTooSoon(stored.deadline)) throw error(422, 'RFQ_DEADLINE_TOO_SOON');
  if (stored.scope === 'INVITED' && !stored.invitedSellerIds.length) throw error(422, 'RFQ_NO_INVITATIONS');
  const published: BuyerRfq = { ...stored, status: 'PUBLISHED', publishedAt: new Date().toISOString() };
  published.bids = simulateExternalBids(published);
  buyerRfqFixtures.upsert(published, (r) => r.id);
  // ChemPol (the demo seller login) sees the request unless it is "invited only" without an invitation.
  if (published.scope !== 'INVITED' || published.invitedSellerIds.includes(CHEMPOL_ID)) {
    sellerRfqFixtures.upsert(sellerRfqOf(published), (r) => r.id);
    DELIVERY_QUOTES[published.id] ??= { ...DELIVERY_QUOTES['ZO-2026-11-0018']! };
  }
  return buyerRfqView(published);
}

// ---------- SCR-118: questions, cancel, demo close ----------

export function answerRfqQuestion(rfqId: string, questionId: string, answer: string): BuyerRfq {
  const rfq = requireRfq(rfqId);
  if (!answer.trim()) throw error(422, 'VALIDATION_ERROR');
  const now = new Date().toISOString();
  const shared = sellerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, questions: r.questions.map((q) => (q.id === questionId ? { ...q, answer: answer.trim(), answeredAt: now } : q)) }),
  );
  if (!shared) {
    buyerRfqFixtures.update(
      (r) => r.id === rfq.id,
      (r) => ({ ...r, questions: r.questions.map((q) => (q.id === questionId ? { ...q, answer: answer.trim(), answeredAt: now } : q)) }),
    );
  }
  return requireRfq(rfq.id);
}

const ACTIVE: BuyerRfqStatus[] = ['PUBLISHED', 'CLOSED', 'NEGOTIATING'];

const closeCounters = (rfqId: string) =>
  counterOfferFixtures.update(
    (c) => c.rfqId === rfqId && c.status === 'OPEN',
    (c) => ({ ...c, status: 'EXPIRED' }),
  );

export function cancelRfq({ rfqId, reason, message }: CancelRfqPayload): BuyerRfq {
  const rfq = requireRfq(rfqId);
  if (!ACTIVE.includes(rfq.status)) throw error(409, 'RFQ_INVALID_TRANSITION');
  buyerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({
      ...r,
      status: 'CANCELLED',
      cancel: { reason, message, at: new Date().toISOString() },
      counter: r.counter ? { ...r.counter, status: 'EXPIRED' } : null,
      bids: r.bids.map((b) => ({ ...b, status: 'REJECTED' as BidStatus })),
    }),
  );
  sellerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, status: 'CANCELLED' }),
  );
  sellerBidFixtures.update(
    (b) => b.rfqId === rfq.id && b.status !== 'WITHDRAWN' && b.status !== 'DRAFT',
    (b) => ({ ...b, status: 'REJECTED', counterId: null }),
  );
  closeCounters(rfq.id);
  return requireRfq(rfq.id);
}

/** Demo only: the deadline passes now (PUBLISHED → CLOSED), so the comparison opens without waiting days. */
export function closeRfqNow(rfqId: string): BuyerRfq {
  const rfq = requireRfq(rfqId);
  if (rfq.status !== 'PUBLISHED') throw error(409, 'RFQ_INVALID_TRANSITION');
  const deadline = at(-60_000);
  buyerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, status: 'CLOSED', deadline }),
  );
  sellerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, status: 'CLOSED', deadline }),
  );
  return requireRfq(rfq.id);
}

// ---------- SCR-119: evaluation, counter-offer ----------

export function patchRfqEvaluation({ rfqId, weights, shortlist, mode, plan }: RfqEvaluationPatch): BuyerRfq {
  const rfq = requireRfq(rfqId);
  if (weights && !weightsValid(weights)) throw error(422, 'RFQ_WEIGHTS_SUM_INVALID');
  if (mode === 'PerItem' && !rfq.awardPerLine) throw error(422, 'SPLIT_NOT_ALLOWED');
  buyerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({
      ...r,
      weights: weights ?? r.weights,
      shortlist: shortlist ?? r.shortlist,
      mode: mode ?? r.mode,
      // A new mode invalidates a hand-made plan; an explicit plan wins.
      plan: plan !== undefined ? plan : mode && mode !== r.mode ? null : r.plan,
      deliveryRequote: plan !== undefined || (mode && mode !== r.mode) ? null : r.deliveryRequote,
    }),
  );
  return requireRfq(rfq.id);
}

/** DLG-115: the single counter-offer round. For ChemPol it lands in the seller's SCR-220 / SCR-221. */
export function sendRfqCounter({ rfqId, sellerId, lines, comment, hours }: SendCounterPayload): BuyerRfq {
  const rfq = requireRfq(rfqId);
  if (rfq.counter || fixtureScenario() === 'counterUsed') throw error(409, 'COUNTER_ROUND_USED');
  if (rfq.status !== 'CLOSED') throw error(409, 'RFQ_INVALID_TRANSITION');
  const bid = rfq.bids.find((b) => b.sellerId === sellerId);
  if (!bid || !awardable(bid)) throw error(409, 'BID_EXPIRED');
  const counterLines = lines.flatMap((l) => {
    const bidLine = bidLineFor(bid, l.rfqLineId);
    const line = rfq.lines.find((x) => x.id === l.rfqLineId);
    if (!bidLine || !line) return [];
    if (toCents(l.price) <= 0 || toCents(l.price) >= toCents(bidLine.unitPrice)) throw error(422, 'COUNTER_PRICE_INVALID', l.rfqLineId);
    return [{ rfqLineId: l.rfqLineId, name: line.name, offerPrice: bidLine.unitPrice, buyerPrice: l.price, quantity: bidLine.quantity }];
  });
  if (!counterLines.length) throw error(422, 'COUNTER_EMPTY');
  const now = new Date().toISOString();
  const dueAt = at(hours * HOUR);
  const id = fixtureId('ctr');
  if (sellerId === CHEMPOL_ID) {
    const sellerBid = sellerBidFixtures.find((b) => b.rfqId === rfq.id)!;
    const offers = sellerOfferFixtures.all();
    const costOf = (lineId: string, price: string) => {
      const sellerLine = sellerBid.lines.find((l) => l.rfqLineId === lineId);
      const offer = offers.find((o) => o.id === (sellerLine?.substitute?.offerId ?? sellerLine?.offerId));
      return offer?.unitCost ?? (Number(price) * 0.85).toFixed(3);
    };
    counterOfferFixtures.upsert(
      {
        id,
        bidId: sellerBid.id,
        rfqId: rfq.id,
        rfqTitle: rfq.title,
        buyerName: BUYER_COMPANY,
        status: 'OPEN',
        dueAt,
        createdAt: now,
        lines: counterLines.map((l) => ({ rfqLineId: l.rfqLineId, name: l.name, myPrice: l.offerPrice, buyerPrice: l.buyerPrice, quantity: l.quantity, unitCost: costOf(l.rfqLineId, l.offerPrice) })),
        policyMinMarginPct: 8,
        answers: null,
        comment,
      },
      (c) => c.id,
    );
    // Margin of the whole offer on the seller's SCR-221: revenue / cost of the lines the counter does not touch.
    const untouched = sellerBid.lines.filter((l) => !l.skipped && !counterLines.some((c) => c.rfqLineId === l.rfqLineId));
    COUNTER_OTHER_LINES[id] = {
      revenue: fromCents(untouched.reduce((sum, l) => sum + toCents(l.substitute?.unitPrice ?? l.unitPrice) * l.quantity, 0)),
      cost: untouched.reduce((sum, l) => sum + Number(costOf(l.rfqLineId, l.unitPrice)) * l.quantity, 0).toFixed(2),
    };
    sellerBidFixtures.update(
      (b) => b.id === sellerBid.id,
      (b) => ({ ...b, status: 'COUNTERED', counterId: id }),
    );
  } else {
    buyerRfqFixtures.update(
      (r) => r.id === rfq.id,
      (r) => ({
        ...r,
        status: 'NEGOTIATING',
        counter: { id, sellerId, sellerName: bid.sellerName, status: 'OPEN', createdAt: now, dueAt, lines: counterLines.map((l) => ({ rfqLineId: l.rfqLineId, name: l.name, offerPrice: l.offerPrice, buyerPrice: l.buyerPrice })), comment },
      }),
    );
  }
  return requireRfq(rfq.id);
}

// ---------- SCR-120 / SCR-121: award ----------

/** Plan used by SCR-120: the saved one (still valid bids only) or the best plan for the mode. */
export function effectivePlan(rfq: BuyerRfq): AwardPlanLine[] {
  const open = rfq.award ? new Set(rfq.award.failedLineIds) : null;
  const lines = open ? rfq.lines.filter((l) => open.has(l.id)) : rfq.lines;
  const scoped = { lines, bids: rfq.bids };
  const fallback = defaultPlan(scoped, rfq.awardPerLine ? rfq.mode : 'Total');
  if (!rfq.plan) return fallback;
  const saved = rfq.plan.filter((p) => lines.some((l) => l.id === p.rfqLineId) && rfq.bids.some((b) => b.sellerId === p.sellerId && bidLineFor(b, p.rfqLineId)));
  return saved.length ? saved : fallback;
}

/** DLG-116: delivery quote from the bids vs a fresh quote per future order. */
export function requoteRfqDelivery(rfqId: string, plan: AwardPlanLine[]): DeliveryRequoteRow[] {
  const rfq = requireRfq(rfqId);
  const changed = fixtureScenario() === 'quoteChanged';
  return planSummary(rfq, plan).orders.map((order, i) => {
    const bid = rfq.bids.find((b) => b.sellerId === order.sellerId)!;
    const fromBid = bidDeliveryCents(bid, order.lines.map((l) => l.line.id));
    const current = changed ? fromBid + (i === 0 ? 1100 : -1200) : fromBid;
    return { sellerId: order.sellerId, sellerName: order.sellerName, linesCount: order.lines.length, fromBid: fromCents(fromBid), current: fromCents(Math.max(0, current)) };
  });
}

/** DLG-116 Akceptuj: the fresh quote is used for the future orders (valid 30 min). */
export function acceptRfqRequote(rfqId: string, rows: DeliveryRequoteRow[]): BuyerRfq {
  const rfq = requireRfq(rfqId);
  buyerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, deliveryRequote: { at: new Date().toISOString(), prices: Object.fromEntries(rows.map((row) => [row.sellerId, row.current])) } }),
  );
  return requireRfq(rfq.id);
}

const RISK_REVIEW_BELOW = 80;

function sellerSummaryOf(bid: BuyerBid): PurchaseOrder['seller'] {
  const demo = Object.values(DEMO_SELLERS).find((s) => s.id === bid.sellerId);
  return { id: bid.sellerId, name: bid.sellerName, city: bid.sellerCity, nip: demo?.nip ?? '', score: bid.reliability };
}

/** DLG-117 "Przydziel i utwórz zamówienia": N orders (seller × address) in the purchase-orders store. */
export function awardRfq({ rfqId, plan, mode }: AwardRfqPayload): { rfq: BuyerRfq; orders: PurchaseOrder[] } {
  const rfq = requireRfq(rfqId);
  const reAward = rfq.status === 'AWARDED' && Boolean(rfq.award?.failedLineIds.length);
  const early = rfq.status === 'PUBLISHED' && rfq.earlyAward && rfq.lines.every((l) => lineBidCount(rfq.bids, l.id) > 0);
  if (!reAward && !early && rfq.status !== 'CLOSED' && rfq.status !== 'NEGOTIATING') throw error(409, 'RFQ_INVALID_TRANSITION');
  if (!plan.length) throw error(422, 'AWARD_EMPTY');
  const sellers = [...new Set(plan.map((p) => p.sellerId))];
  const nameOf = (sellerId: string | undefined) => rfq.bids.find((b) => b.sellerId === sellerId)?.sellerName ?? '';
  // Scenarios for the X frames of SCR-120: the state changed between the comparison and the award.
  const scenario = fixtureScenario();
  if ((!rfq.awardPerLine || scenario === 'splitNotAllowed') && sellers.length > 1) throw error(422, 'SPLIT_NOT_ALLOWED');
  if (scenario === 'sellerBlocked') throw error(422, 'SELLER_BLOCKED', nameOf(sellers[0]));
  if (scenario === 'awardBidExpired') throw error(409, 'BID_EXPIRED', nameOf(sellers[sellers.length - 1]));
  for (const sellerId of sellers) {
    const bid = rfq.bids.find((b) => b.sellerId === sellerId);
    if (bid?.blocked) throw error(422, 'SELLER_BLOCKED', bid.sellerName);
    if (!bid || bid.expired || !awardable(bid)) throw error(409, 'BID_EXPIRED', bid?.sellerName ?? sellerId);
  }
  const unmapped = plan.find((p) => rfq.lines.find((l) => l.id === p.rfqLineId)?.source === 'DESCRIPTIVE' && !p.mappedProductId);
  if (unmapped) throw error(422, 'FREE_TEXT_UNMAPPED', rfq.lines.find((l) => l.id === unmapped.rfqLineId)?.name);
  // I11 like the backend: per line Σ ≤ requested, each entry ≤ the bid's quantity and ≥ the offer MOQ
  const issue = awardPlanIssues(rfq, plan)[0];
  if (issue) throw error(422, issue.code, rfq.lines.find((l) => l.id === issue.rfqLineId)?.name);

  // Scenario: the reservation of the last line fails — the line is open again (SCR-121 S2).
  const failedLineIds = fixtureScenario() === 'awardFailed' && !reAward && plan.length > 1 ? [plan[plan.length - 1]!.rfqLineId] : [];
  const awarded = plan.filter((p) => !failedLineIds.includes(p.rfqLineId));
  const summary = planSummary(rfq, awarded, failedLineIds.length ? {} : (rfq.deliveryRequote?.prices ?? {}));
  const location = DELIVERY_LOCATIONS.find((l) => l.id === rfq.deliveryLocationId) ?? DELIVERY_LOCATIONS[0]!;
  const day = new Date(rfq.deliveryBy ?? at(7 * DAY));
  const windowAt = (hour: number) => {
    const d = new Date(day);
    d.setHours(hour, 0, 0, 0);
    return d.toISOString();
  };
  const groupId = fixtureId('grp');
  const orders = createAwardOrders(
    groupId,
    location,
    summary.orders.map((order) => {
      const bid = rfq.bids.find((b) => b.sellerId === order.sellerId)!;
      const lines: PurchaseOrderLine[] = order.lines.map((l) => {
        const productId = l.line.masterProductId ?? l.mappedProductId ?? l.line.id;
        const mappedName = l.line.source === 'DESCRIPTIVE' ? rfq.bids.flatMap((b) => b.lines).find((x) => x.proposedProduct?.id === l.mappedProductId)?.proposedProduct?.name : undefined;
        return {
          offerId: `${productId}--${order.sellerId}`,
          masterProductId: productId,
          productName: mappedName ?? (l.bidLine.substitute ? `${l.line.name} (${l.bidLine.substitute.name})` : l.line.name),
          gtin: l.line.gtin ?? '',
          quantity: l.quantity,
          unit: l.line.unit,
          unitPrice: l.bidLine.unitPrice,
          priceSource: 'przetarg',
          lineNet: l.value,
        };
      });
      return { seller: sellerSummaryOf(bid), lines, window: { start: windowAt(8), end: windowAt(12) }, deliveryNet: order.deliveryNet, riskReview: bid.reliability < RISK_REVIEW_BELOW };
    }),
  );
  reserveSubmitted(groupId);

  const whole = bestWhole(rfq.lines, rfq.bids);
  const previous = rfq.award;
  const totalNet = fromCents(toCents(summary.net) + toCents(reAward ? previous?.totalNet : '0'));
  const statusOf = (bid: BuyerBid): BidStatus => {
    const won = awarded.filter((p) => p.sellerId === bid.sellerId).length + (reAward && ['ACCEPTED', 'PARTIALLY_ACCEPTED'].includes(bid.status) ? 1 : 0);
    if (!won) return 'REJECTED';
    return won >= bid.lines.filter((l) => l.quantity > 0).length ? 'ACCEPTED' : 'PARTIALLY_ACCEPTED';
  };
  buyerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({
      ...r,
      status: 'AWARDED',
      mode,
      plan: null,
      deliveryRequote: null,
      counter: r.counter && r.counter.status === 'OPEN' ? { ...r.counter, status: 'EXPIRED' } : r.counter,
      bids: r.bids.map((b) => ({ ...b, status: statusOf(rfq.bids.find((x) => x.sellerId === b.sellerId) ?? b) })),
      award: {
        at: new Date().toISOString(),
        mode,
        orderIds: [...(reAward ? (previous?.orderIds ?? []) : []), ...orders.map((o) => o.id)],
        totalNet,
        bestWholeNet: reAward ? (previous?.bestWholeNet ?? null) : (whole?.total ?? null),
        bestWholeSeller: reAward ? (previous?.bestWholeSeller ?? null) : (rfq.bids.find((b) => b.sellerId === whole?.sellerId)?.sellerName ?? null),
        targetNet: targetTotal(rfq.lines),
        failedLineIds,
      },
    }),
  );
  sellerRfqFixtures.update(
    (r) => r.id === rfq.id,
    (r) => ({ ...r, status: 'AWARDED' }),
  );
  const chempol = rfq.bids.find((b) => b.sellerId === CHEMPOL_ID);
  if (chempol) {
    const status = statusOf(chempol);
    const order = orders.find((o) => o.seller.id === CHEMPOL_ID);
    sellerBidFixtures.update(
      (b) => b.rfqId === rfq.id && b.status !== 'WITHDRAWN' && b.status !== 'DRAFT',
      (b) => ({ ...b, status, counterId: null, orderNumber: order?.number ?? b.orderNumber }),
    );
  }
  closeCounters(rfq.id);
  return { rfq: requireRfq(rfq.id), orders };
}

/** Orders created by the award (SCR-121), newest award last. */
export const awardOrders = (rfq: BuyerRfq): PurchaseOrder[] =>
  (rfq.award?.orderIds ?? []).map((id) => purchaseOrdersFixtures.find((o) => o.id === id)).filter((o): o is PurchaseOrder => Boolean(o));

export { MIN_SELLER_RELIABILITY };
