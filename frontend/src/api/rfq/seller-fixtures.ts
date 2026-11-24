import { createFixtureCollection } from '@/api/fixture-store';

import type { CounterOffer, DeliveryQuote, SellerBid, SellerRfq, SellerRfqBoardSummary, SellerRfqLine } from './seller-types';

// TODO(api): seller-side PF-02 demo (ChemPol S.A. answering Hurtownia Bracia Nowak's ZO/2026/11/0018).
// Deadlines are relative to "now" so the countdowns in SCR-217/218/221 stay live.
const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const at = (ms: number) => new Date(Date.now() + ms).toISOString();

const line = (id: string, name: string, quantity: number, matchedOfferId: string | null, deliveryInDays: number, extra: Partial<SellerRfqLine> = {}): SellerRfqLine => ({
  id,
  name,
  quantity,
  unit: 'szt.',
  deliveryBy: at(deliveryInDays * DAY),
  descriptive: false,
  matchedOfferId,
  targetPrice: null,
  ...extra,
});

const terms = {
  currency: 'PLN',
  partialQuantities: true,
  substitutesAllowed: true,
  awardPerLine: true,
  negotiationRounds: 1,
  targetPriceVisible: false,
};

export const INITIAL_SELLER_RFQS = (): SellerRfq[] => [
  {
    id: 'ZO-2026-11-0018',
    number: 'ZO/2026/11/0018',
    title: 'Opakowania na grudzień 2026',
    buyerName: 'Hurtownia Bracia Nowak',
    buyerLegalName: 'Hurtownia Bracia Nowak sp. j.',
    buyerCity: 'Warszawa',
    deliveryAddress: 'Warszawa (Włochy)',
    scope: 'INVITATION',
    status: 'PUBLISHED',
    category: 'Opakowania',
    deadline: at(2 * DAY + 2 * HOUR + 48 * 60_000),
    ...terms,
    lines: [
      line('0018-1', 'Folia stretch 23 µm, 500 mm', 400, 'off-fs-23-500', 11),
      line('0018-2', 'Taśma pakowa 48 mm × 66 m', 720, 'off-tp-48-66', 11),
      line('0018-3', 'Karton klapowy 600×400×400', 600, 'off-kk-640', 11),
      line('0018-4', 'Narożniki 50×50 mm', 3000, null, 11, { descriptive: true }),
    ],
    questions: [
      { id: 'q-1', lineId: null, text: 'Dostawa na rampę czy pod drzwi?', author: 'PakSerwis', answer: 'rampa nr 2, 7:00–15:00' },
      { id: 'q-2', lineId: '0018-1', text: 'Czy dopuszczacie folię 20 µm?', author: 'Folmax', answer: null },
    ],
  },
  {
    id: 'ZO-2026-11-0016',
    number: 'ZO/2026/11/0016',
    title: 'Środki czystości — Q1 2027',
    buyerName: 'Delikatesy Centrum',
    buyerLegalName: 'Delikatesy Centrum sp. z o.o.',
    buyerCity: 'Łódź',
    deliveryAddress: 'Łódź (Widzew)',
    scope: 'CATEGORY',
    status: 'PUBLISHED',
    category: 'Chemia',
    deadline: at(5 * DAY + 3 * HOUR),
    ...terms,
    lines: [
      line('0016-1', 'Środek czyszczący ChemPol Pro 5 l', 60, 'off-cp-pro-5', 14),
      line('0016-2', 'Środek do mycia podłóg 5 l', 40, 'off-cp-fl-5', 14),
      line('0016-3', 'Rękawice nitrylowe M, 100 szt.', 50, null, 14),
      line('0016-4', 'Ręczniki papierowe ZZ, 4000 listków', 80, null, 14),
      line('0016-5', 'Worki na śmieci 120 l', 100, null, 14),
      line('0016-6', 'Płyn do naczyń 5 l', 30, null, 14, { descriptive: true }),
    ],
    questions: [],
  },
  {
    id: 'ZO-2026-11-0023',
    number: 'ZO/2026/11/0023',
    title: 'Rękawice nitrylowe — kontrakt roczny',
    buyerName: 'Szpital Wojewódzki',
    buyerLegalName: 'Szpital Wojewódzki w Szczecinie',
    buyerCity: 'Szczecin',
    deliveryAddress: 'Szczecin (Pomorzany)',
    scope: 'PUBLIC',
    status: 'PUBLISHED',
    category: 'BHP',
    deadline: at(8 * DAY + 5 * HOUR),
    ...terms,
    targetPriceVisible: true,
    lines: [
      line('0023-1', 'Rękawice nitrylowe L, 100 szt.', 1200, null, 21, { targetPrice: '17.90' }),
      line('0023-2', 'Środek czyszczący ChemPol Pro 5 l', 200, 'off-cp-pro-5', 21, { targetPrice: '37.00' }),
    ],
    questions: [],
  },
  {
    id: 'ZO-2026-11-0025',
    number: 'ZO/2026/11/0025',
    title: 'Folia i taśmy — magazyn Gdańsk',
    buyerName: 'Hotel Radisson',
    buyerLegalName: 'Radisson Hotel Gdańsk sp. z o.o.',
    buyerCity: 'Gdańsk',
    deliveryAddress: 'Gdańsk (Śródmieście)',
    scope: 'CATEGORY',
    status: 'PUBLISHED',
    category: 'Opakowania',
    deadline: at(10 * DAY + 2 * HOUR),
    ...terms,
    lines: [
      line('0025-1', 'Folia stretch 23 µm, 500 mm', 250, 'off-fs-23-500', 18),
      line('0025-2', 'Taśma pakowa 48 mm × 66 m', 480, 'off-tp-48-66', 18),
      line('0025-3', 'Folia bąbelkowa 1 m × 100 m', 40, null, 18, { descriptive: true }),
    ],
    questions: [],
  },
  {
    id: 'ZO-2026-10-0011',
    number: 'ZO/2026/10/0011',
    title: 'Palety EUR — magazyn Łódź',
    buyerName: 'Hotel Radisson',
    buyerLegalName: 'Radisson Hotel Gdańsk sp. z o.o.',
    buyerCity: 'Łódź',
    deliveryAddress: 'Łódź (Teofilów)',
    scope: 'CATEGORY',
    status: 'AWARDED',
    category: 'Opakowania',
    deadline: at(-34 * DAY),
    ...terms,
    lines: [line('0011-1', 'Paleta EUR 1200×800, nowa', 300, null, -25, { descriptive: true })],
    questions: [],
  },
  {
    id: 'ZO-2026-09-0004',
    number: 'ZO/2026/09/0004',
    title: 'Chemia — kontrakt Q4',
    buyerName: 'Szpital Wojewódzki',
    buyerLegalName: 'Szpital Wojewódzki w Szczecinie',
    buyerCity: 'Szczecin',
    deliveryAddress: 'Szczecin (Pomorzany)',
    scope: 'INVITATION',
    status: 'CLOSED',
    category: 'Chemia',
    deadline: at(-55 * DAY),
    ...terms,
    lines: [
      line('0004-1', 'Środek czyszczący ChemPol Pro 5 l', 200, 'off-cp-pro-5', -45),
      line('0004-2', 'Środek do mycia podłóg 5 l', 40, 'off-cp-fl-5', -45),
    ],
    questions: [],
  },
];

export const sellerRfqFixtures = createFixtureCollection<SellerRfq>(INITIAL_SELLER_RFQS);

const quote = (pallets: number, distanceKm: number, transport: string, fuelSurcharge: string, windowFee: string, total: string): DeliveryQuote => ({
  pallets,
  distanceKm,
  transport,
  fuelSurchargePct: 9,
  fuelSurcharge,
  window: '8:00–12:00',
  windowFee,
  total,
});

/** Platform delivery quotes from my warehouse (SZC1) to the RFQ address — "Wycena dostawy (platforma)". */
export const DELIVERY_QUOTES: Record<string, DeliveryQuote> = {
  'ZO-2026-11-0018': quote(3, 524, '312.00', '28.08', '43.92', '384.00'),
  'ZO-2026-11-0016': quote(1, 556, '0.00', '0.00', '0.00', '0.00'),
  'ZO-2026-11-0023': quote(4, 12, '96.00', '8.64', '43.92', '148.56'),
  'ZO-2026-11-0025': quote(2, 366, '228.00', '20.52', '43.92', '292.44'),
  'ZO-2026-10-0011': quote(2, 556, '0.00', '0.00', '0.00', '0.00'),
  'ZO-2026-09-0004': quote(2, 12, '0.00', '0.00', '0.00', '0.00'),
};

export const INITIAL_SELLER_BIDS = (): SellerBid[] => {
  const rfqs = INITIAL_SELLER_RFQS();
  const deadlineOf = (id: string) => rfqs.find((r) => r.id === id)!.deadline;
  const plus = (iso: string, days: number) => new Date(new Date(iso).getTime() + days * DAY).toISOString();
  return [
    {
      id: 'bid-0018',
      rfqId: 'ZO-2026-11-0018',
      rfqNumber: 'ZO/2026/11/0018',
      rfqTitle: 'Opakowania na grudzień 2026',
      buyerName: 'Hurtownia Bracia Nowak',
      status: 'COUNTERED',
      lines: [
        { rfqLineId: '0018-1', name: 'Folia stretch 23 µm, 500 mm, 2,4 kg', offerId: 'off-fs-23-500', unitPrice: '17.00', quantity: 400, leadTimeDays: 3 },
        { rfqLineId: '0018-2', name: 'Taśma pakowa 48 mm × 66 m, brązowa', offerId: 'off-tp-48-66', unitPrice: '2.55', quantity: 720, leadTimeDays: 3 },
        { rfqLineId: '0018-3', name: 'Karton klapowy 600×400×400 mm, 5W', offerId: 'off-kk-640', unitPrice: '4.80', quantity: 600, leadTimeDays: 3 },
        { rfqLineId: '0018-4', name: 'Narożniki kartonowe 50×50 mm', offerId: 'off-no-50', unitPrice: '0.42', quantity: 3000, leadTimeDays: 5 },
      ],
      validUntil: plus(deadlineOf('ZO-2026-11-0018'), 7),
      warehouseId: 'wh-szc1',
      notes: 'Wysyłka paletowa, 3 palety EUR. Możliwa dostawa w 2 partiach.',
      delivery: DELIVERY_QUOTES['ZO-2026-11-0018']!,
      total: '13160.00',
      submittedAt: at(-DAY),
      counterId: 'ctr-0018',
      orderNumber: null,
    },
    {
      id: 'bid-0016',
      rfqId: 'ZO-2026-11-0016',
      rfqNumber: 'ZO/2026/11/0016',
      rfqTitle: 'Środki czystości — Q1 2027',
      buyerName: 'Delikatesy Centrum',
      status: 'SUBMITTED',
      lines: [
        { rfqLineId: '0016-1', name: 'Środek czyszczący ChemPol Pro 5 l', offerId: 'off-cp-pro-5', unitPrice: '38.50', quantity: 60, leadTimeDays: 2 },
        { rfqLineId: '0016-2', name: 'Środek do mycia podłóg 5 l', offerId: null, unitPrice: '0.00', quantity: 0, leadTimeDays: 0, skipped: true },
      ],
      validUntil: plus(deadlineOf('ZO-2026-11-0016'), 7),
      warehouseId: 'wh-szc1',
      notes: '',
      delivery: DELIVERY_QUOTES['ZO-2026-11-0016']!,
      total: '2310.00',
      submittedAt: at(-2 * DAY),
      counterId: null,
      orderNumber: null,
    },
    {
      id: 'bid-0011',
      rfqId: 'ZO-2026-10-0011',
      rfqNumber: 'ZO/2026/10/0011',
      rfqTitle: 'Palety EUR — magazyn Łódź',
      buyerName: 'Hotel Radisson',
      status: 'PARTIALLY_ACCEPTED',
      lines: [{ rfqLineId: '0011-1', name: 'Paleta EUR 1200×800, nowa', offerId: null, unitPrice: '12.40', quantity: 300, leadTimeDays: 4 }],
      validUntil: null,
      warehouseId: 'wh-szc1',
      notes: '',
      delivery: DELIVERY_QUOTES['ZO-2026-10-0011']!,
      total: '3720.00',
      submittedAt: at(-36 * DAY),
      counterId: 'ctr-0011',
      orderNumber: 'ZAM/2026/10/0098',
    },
    {
      id: 'bid-0004',
      rfqId: 'ZO-2026-09-0004',
      rfqNumber: 'ZO/2026/09/0004',
      rfqTitle: 'Chemia — kontrakt Q4',
      buyerName: 'Szpital Wojewódzki',
      status: 'REJECTED',
      lines: [
        { rfqLineId: '0004-1', name: 'Środek czyszczący ChemPol Pro 5 l', offerId: 'off-cp-pro-5', unitPrice: '38.50', quantity: 200, leadTimeDays: 3 },
        { rfqLineId: '0004-2', name: 'Środek do mycia podłóg ChemPol 5 l', offerId: 'off-cp-fl-5', unitPrice: '31.00', quantity: 40, leadTimeDays: 3 },
      ],
      validUntil: null,
      warehouseId: 'wh-szc1',
      notes: '',
      delivery: DELIVERY_QUOTES['ZO-2026-09-0004']!,
      total: '8940.00',
      submittedAt: at(-57 * DAY),
      counterId: null,
      orderNumber: null,
    },
  ];
};

export const sellerBidFixtures = createFixtureCollection<SellerBid>(INITIAL_SELLER_BIDS);

export const INITIAL_COUNTER_OFFERS = (): CounterOffer[] => [
  {
    id: 'ctr-0018',
    bidId: 'bid-0018',
    rfqId: 'ZO-2026-11-0018',
    rfqTitle: 'Opakowania na grudzień 2026',
    buyerName: 'Hurtownia Bracia Nowak',
    status: 'OPEN',
    dueAt: at(47 * HOUR + 12 * 60_000),
    createdAt: at(-48 * 60_000),
    lines: [
      { rfqLineId: '0018-2', name: 'Taśma pakowa 48 mm × 66 m, brązowa', myPrice: '2.55', buyerPrice: '2.40', quantity: 720, unitCost: '2.102' },
      { rfqLineId: '0018-3', name: 'Karton klapowy 600×400×400 mm, 5W', myPrice: '4.80', buyerPrice: '4.70', quantity: 600, unitCost: '4.145' },
    ],
    policyMinMarginPct: 8,
    answers: null,
    comment: '',
  },
  {
    id: 'ctr-0011',
    bidId: 'bid-0011',
    rfqId: 'ZO-2026-10-0011',
    rfqTitle: 'Palety EUR — magazyn Łódź',
    buyerName: 'Hotel Radisson',
    status: 'EXPIRED',
    dueAt: at(-32 * DAY),
    createdAt: at(-34 * DAY),
    lines: [{ rfqLineId: '0011-1', name: 'Paleta EUR 1200×800, nowa', myPrice: '12.40', buyerPrice: '11.90', quantity: 300, unitCost: '10.60' }],
    policyMinMarginPct: 8,
    answers: null,
    comment: '',
  },
];

export const counterOfferFixtures = createFixtureCollection<CounterOffer>(INITIAL_COUNTER_OFFERS);

/**
 * Revenue and cost of the bid lines a counter-offer does not touch (margin of the whole offer after the
 * change, SCR-221 "Marża po zmianie"). Keyed by counter id.
 */
export const COUNTER_OTHER_LINES: Record<string, { revenue: string; cost: string }> = {
  'ctr-0018': { revenue: '8060.00', cost: '6848.11' },
  'ctr-0011': { revenue: '0.00', cost: '0.00' },
};

/** Saved answer draft shown when the seller opens the counter (Figma SCR-221 demo values). */
export const COUNTER_DRAFTS: Record<string, { answers: { rfqLineId: string; answer: 'ACCEPT' | 'NEW_PRICE' | 'REJECT'; newPrice?: string }[]; comment: string }> = {
  'ctr-0018': {
    answers: [
      { rfqLineId: '0018-2', answer: 'NEW_PRICE', newPrice: '2.45' },
      { rfqLineId: '0018-3', answer: 'ACCEPT' },
    ],
    comment: 'Kartony przyjmujemy. Taśma 2,45 zł — to nasza najniższa cena przy tym wolumenie.',
  },
};

export const SELLER_RFQ_SUMMARY: SellerRfqBoardSummary = { submitted30d: 11, winRatePct: 36, wonLines: 7, wonValue: '41280.00' };

/** My company (bids are anonymous to other bidders). */
export const SELLER_COMPANY_NAME = 'ChemPol S.A.';
