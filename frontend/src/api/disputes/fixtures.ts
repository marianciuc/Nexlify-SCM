import { createFixtureCollection } from '@/api/fixture-store';
import { ApiError } from '@/api/http';

import type { Dispute, DisputeInvoiceLine, RegisterDisputeInput } from './types';

/**
 * Seed = Figma SCR-723 (95:7086) / SCR-724 (95:2766): SPR/2026/11/0004…0007. Deadlines are relative to "now"
 * so the SLA column keeps the Figma mix (one overdue, the rest running). SPR/2026/11/0009 is the buyer-side
 * `?scenario=disputed` frame (api/orders/purchase-queries.ts) and is not seeded here.
 */
const HOUR = 3600 * 1000;
const inHours = (h: number) => new Date(Date.now() + h * HOUR).toISOString();

/** Hand-drawn "J. Nowak" in a 320×100 box (DLG-107 viewer). */
const SIGNATURE =
  'M18 70 C 30 30, 46 28, 52 60 S 70 86, 84 52 C 92 34, 104 30, 108 58 C 112 78, 128 76, 140 50 C 150 30, 166 34, 170 56 S 196 80, 214 46 C 226 26, 244 36, 250 58 C 256 74, 280 70, 302 40';

const line = (name: string, quantity: number, unitPriceNet: string, net: string, vat: string, gross: string): DisputeInvoiceLine => ({
  name,
  quantity,
  unitPriceNet,
  vatRate: 23,
  net,
  vat,
  gross,
});

function seed(): Dispute[] {
  return [
    {
      id: 'SPR/2026/11/0007',
      number: 'SPR/2026/11/0007',
      orderId: 'ZAM/2026/11/0142',
      orderNumber: 'ZAM/2026/11/0142',
      buyer: { companyId: 'cmp-nowak', name: 'Hurtownia Bracia Nowak' },
      seller: { companyId: 'cmp-chempol', name: 'ChemPol S.A.' },
      reason: 'damage',
      status: 'UNDER_REVIEW',
      buyerStatement: 'Dwa kanistry z pękniętym korpusem, wyciek przy rozładunku.',
      claimQuantity: 2,
      claimAmount: '94.71',
      buyerPhotos: 1,
      sellerStatement: 'Przyjmujemy reklamację, prosimy o korektę zamiast wymiany.',
      sellerProposal: 'CREDIT',
      sellerEvidence: 'WZ/SZC1/2026/11/0311',
      invoice: { number: 'FV/2026/11/00127', totalGross: '14145.00', line: line('Środek czyszczący ChemPol Pro 5 l', 2, '38.50', '77.00', '17.71', '94.71') },
      delivery: {
        podAt: '2026-11-20T13:42:00+01:00',
        signedBy: 'J. Nowak',
        podNote: 'Paleta 2 · 2 szt. · uszkodzone opakowanie',
        seal: 'PL-2026-118842',
        sealIntact: true,
        gpsDistanceM: 18,
        trip: 'TR-0412',
        driver: 'Tomasz Mazur',
        shipmentNumber: 'DST/2026/11/0087',
        signaturePath: SIGNATURE,
        photos: 2,
        handlingUnits: '4 palety · 4/4',
      },
      openedAt: inHours(-26),
      slaDueAt: inHours(22),
      paymentWindowEndsAt: inHours(46.24),
      assignee: 'Anna Zielińska',
    },
    {
      id: 'SPR/2026/11/0006',
      number: 'SPR/2026/11/0006',
      orderId: 'ZAM/2026/11/0138',
      orderNumber: 'ZAM/2026/11/0138',
      buyer: { companyId: 'cmp-maxbud', name: 'Max-Bud' },
      seller: { companyId: 'cmp-pakserwis', name: 'PakSerwis sp. z o.o.' },
      reason: 'shortage',
      status: 'OPEN',
      buyerStatement: 'Brak jednej palety kartonów — 120 szt. mniej niż na WZ.',
      claimQuantity: 120,
      claimAmount: '412.20',
      buyerPhotos: 3,
      invoice: { number: 'FV/2026/11/00119', totalGross: '2061.00', line: line('Karton klapowy 600×400×400 mm, 5W', 120, '2.79', '335.12', '77.08', '412.20') },
      delivery: {
        podAt: '2026-11-19T10:05:00+01:00',
        signedBy: 'M. Wójcik',
        podNote: 'Paleta 3 · brak',
        seal: 'PL-2026-118790',
        sealIntact: true,
        gpsDistanceM: 9,
        trip: 'TR-0405',
        driver: 'Paweł Krawczyk',
        shipmentNumber: 'DST/2026/11/0079',
        signaturePath: SIGNATURE,
        photos: 3,
        handlingUnits: '2 palety · 2/3',
      },
      openedAt: inHours(-50),
      slaDueAt: inHours(-2),
      paymentWindowEndsAt: inHours(20),
    },
    {
      id: 'SPR/2026/11/0005',
      number: 'SPR/2026/11/0005',
      orderId: 'ZAM/2026/11/0131',
      orderNumber: 'ZAM/2026/11/0131',
      buyer: { companyId: 'cmp-delikatesy', name: 'Delikatesy Centrum' },
      seller: { companyId: 'cmp-folmax', name: 'Folmax sp. z o.o.' },
      reason: 'mismatch',
      status: 'OPEN',
      buyerStatement: 'Dostarczono folię 17 µm zamiast zamówionej 23 µm.',
      claimQuantity: 20,
      claimAmount: '1230.00',
      buyerPhotos: 2,
      invoice: { number: 'FV/2026/11/00112', totalGross: '3690.00', line: line('Folia stretch 23 µm, 500 mm, 2,4 kg', 20, '50.00', '1000.00', '230.00', '1230.00') },
      delivery: {
        podAt: '2026-11-21T09:12:00+01:00',
        signedBy: 'K. Lewandowska',
        seal: 'PL-2026-118901',
        sealIntact: true,
        gpsDistanceM: 24,
        trip: 'TR-0415',
        driver: 'Tomasz Mazur',
        shipmentNumber: 'DST/2026/11/0091',
        signaturePath: SIGNATURE,
        photos: 1,
        handlingUnits: '1 paleta · 1/1',
      },
      openedAt: inHours(-8),
      slaDueAt: inHours(40),
      paymentWindowEndsAt: inHours(64),
    },
    {
      id: 'SPR/2026/11/0004',
      number: 'SPR/2026/11/0004',
      orderId: 'ZAM/2026/11/0117',
      orderNumber: 'ZAM/2026/11/0117',
      buyer: { companyId: 'cmp-nowak', name: 'Hurtownia Bracia Nowak' },
      seller: { companyId: 'cmp-elektrohurt', name: 'Elektro-Hurt Kraków' },
      reason: 'other',
      status: 'RESOLVED_CREDIT',
      buyerStatement: 'Na fakturze cena wyższa niż w potwierdzonej ofercie.',
      claimQuantity: 30,
      claimAmount: '86.10',
      buyerPhotos: 0,
      sellerStatement: 'Błąd cennika — zgadzamy się na korektę.',
      sellerProposal: 'CREDIT',
      invoice: { number: 'FV/2026/11/00098', totalGross: '1476.00', line: line('Rękawice nitrylowe M, 100 szt.', 30, '2.33', '70.00', '16.10', '86.10') },
      openedAt: '2026-11-14T11:20:00+01:00',
      slaDueAt: '2026-11-16T11:20:00+01:00',
      assignee: 'Anna Zielińska',
      resolution: {
        decision: 'CREDIT',
        amount: '86.10',
        justification: 'Cena na fakturze niezgodna z ofertą; sprzedawca uznał roszczenie.',
        creditNoteNumber: 'FK/2026/11/00003',
        resolvedAt: '2026-11-15T16:40:00+01:00',
        resolvedBy: 'Anna Zielińska',
      },
    },
  ];
}

export const disputesFixtures = createFixtureCollection<Dispute>(seed);

/** Month-to-date figures outside the four seeded rows (Figma KPIs: 19 godz., −4 godz., Korekty 4 · 512,40 zł). */
export const disputeStatsBase = {
  avgResolutionHours: 19,
  avgResolutionDeltaHours: -4,
  creditsBefore: 3,
  creditsAmountBefore: '426.30',
};

let creditNoteSeq = 3;
/** FK/2026/11/00004, 00005 … (Figma DLG-721: the next credit note is FK/2026/11/00004). */
export function nextCreditNoteNumber(): string {
  creditNoteSeq += 1;
  return `FK/2026/11/${String(creditNoteSeq).padStart(5, '0')}`;
}

export function findDisputeByOrder(orderId: string): Dispute | undefined {
  return disputesFixtures.find((d) => d.orderId === orderId || d.orderNumber === orderId);
}

function nextDisputeNumber(): string {
  const max = disputesFixtures
    .all()
    .map((d) => Number(d.number.split('/').pop()))
    .reduce((a, b) => Math.max(a, b), 8);
  return `SPR/2026/11/${String(max + 1).padStart(4, '0')}`;
}

/**
 * Buyer DLG-106 → shared store (fixture mode). Throws 409 DISPUTE_EXISTS when the order already has a dispute.
 * The dispute starts OPEN with a 48 h resolution SLA.
 */
export function registerDispute(input: RegisterDisputeInput): Dispute {
  if (findDisputeByOrder(input.orderId)) {
    throw new ApiError({ status: 409, code: 'DISPUTE_EXISTS', detail: 'Order already has a dispute' });
  }
  const number = nextDisputeNumber();
  const gross = input.claimAmount;
  const dispute: Dispute = {
    id: number,
    number,
    orderId: input.orderId,
    orderNumber: input.orderNumber,
    buyer: input.buyer,
    seller: input.seller,
    reason: input.reason,
    status: 'OPEN',
    buyerStatement: input.description,
    claimQuantity: input.quantity,
    claimAmount: gross,
    buyerPhotos: input.photos ?? 0,
    invoice: input.invoice ?? {
      number: '—',
      totalGross: gross,
      line: { name: '—', quantity: input.quantity, unitPriceNet: '0.00', vatRate: 23, net: '0.00', vat: '0.00', gross },
    },
    openedAt: new Date().toISOString(),
    slaDueAt: inHours(48),
  };
  return disputesFixtures.upsert(dispute, (d) => d.id);
}
