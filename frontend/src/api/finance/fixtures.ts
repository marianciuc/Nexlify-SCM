/**
 * Figma demo data for page 06 Finanse i ryzyko (SCR-601…608). Risk-review SLA times are relative to the
 * moment the store is seeded, so the queue always shows "1 godz. 12 min" etc. Orders that the buyer places
 * with `?scenario=riskReview` (PF-09) join the queue from the purchase-order store (`syncOrderReviews`).
 */
import { createFixtureCollection } from '@/api/fixture-store';
import { BUYER_COMPANY, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';

import type {
  BankTransfer,
  BankTransferStats,
  CommissionAccrual,
  CommissionRate,
  CommissionRateChange,
  CompanyRiskScore,
  ManualRefund,
  PlatformFinanceSummary,
  RiskFactorRow,
  RiskQueueStats,
  RiskReview,
  RiskScoreFactor,
} from './types';

const MINUTE = 60 * 1000;
const minutesAgo = (m: number) => new Date(Date.now() - m * MINUTE).toISOString();

// ---------------------------------------------------------------------------------------- SCR-601

const k = (thousands: number) => thousands * 1000;

export const platformFinanceFixture: PlatformFinanceSummary = {
  period: '2026-11',
  asOf: '2026-11-21',
  gmv: '1284600.00',
  gmvDeltaPct: 12.4,
  revenue: '61240.00',
  revenueDeltaPct: 9.1,
  takeRate: 4.77,
  takeRateDeltaPp: -0.14,
  takeRateTarget: [4.5, 5.0],
  commissionInvoices: 212,
  commissionInvoicesToIssue: 8,
  months: [
    { month: '2026-06', commission: k(36), logisticsMargin: k(18), other: k(6) },
    { month: '2026-07', commission: k(48), logisticsMargin: k(12), other: k(7) },
    { month: '2026-08', commission: k(42), logisticsMargin: k(21), other: k(5) },
    { month: '2026-09', commission: k(65), logisticsMargin: k(15), other: k(9) },
    { month: '2026-10', commission: k(54), logisticsMargin: k(18), other: k(6) },
    { month: '2026-11', commission: k(77), logisticsMargin: k(12), other: k(4) },
  ],
  shortcuts: {
    accruals: 212,
    accrualsPending: 8,
    rateCategories: 14,
    lastRateChange: '2026-11-01',
    unassignedTransfers: 3,
    refundsToDo: 2,
  },
};

// ---------------------------------------------------------------------------------------- SCR-602

export const commissionAccrualsFixtures = createFixtureCollection<CommissionAccrual>(() => [
  { id: 'acc-0127', orderNumber: 'ZAM/2026/11/0127', sellerName: 'ChemPol S.A.', orderNet: '14145.00', rate: 5, commission: '707.25', invoiceNumber: 'FK/COM/2026/11/0098', status: 'INVOICED', period: '2026-11', accruedAt: '2026-11-04T10:12:00+01:00' },
  { id: 'acc-0133', orderNumber: 'ZAM/2026/11/0133', sellerName: 'PakSerwis sp. z o.o.', orderNet: '7478.40', rate: 4.5, commission: '336.53', invoiceNumber: 'FK/COM/2026/11/0101', status: 'INVOICED', period: '2026-11', accruedAt: '2026-11-09T14:40:00+01:00' },
  { id: 'acc-0139', orderNumber: 'ZAM/2026/11/0139', sellerName: 'Folmax sp. z o.o.', orderNet: '3210.00', rate: 6, commission: '192.60', invoiceNumber: null, status: 'ACCRUED', period: '2026-11', accruedAt: '2026-11-17T09:05:00+01:00' },
  { id: 'acc-0144', orderNumber: 'ZAM/2026/11/0144', sellerName: 'ChemPol S.A.', orderNet: '22860.00', rate: 5, commission: '1143.00', invoiceNumber: null, status: 'ACCRUED', period: '2026-11', accruedAt: '2026-11-20T16:22:00+01:00' },
  { id: 'acc-0107', orderNumber: 'ZAM/2026/11/0107', sellerName: 'PakSerwis sp. z o.o.', orderNet: '-94.71', rate: 4.5, commission: '-4.26', invoiceNumber: 'FK/COM/2026/11/0103', status: 'CORRECTION', period: '2026-11', accruedAt: '2026-11-12T11:30:00+01:00' },
  { id: 'acc-0098', orderNumber: 'ZAM/2026/10/0098', sellerName: 'ChemPol S.A.', orderNet: '9820.00', rate: 5, commission: '491.00', invoiceNumber: 'FK/COM/2026/10/0087', status: 'INVOICED', period: '2026-10', accruedAt: '2026-10-21T10:00:00+02:00' },
]);

/** Billing periods of the "Okres" facet, newest first. */
export const COMMISSION_PERIODS = ['2026-11', '2026-10'] as const;

// ---------------------------------------------------------------------------------- SCR-603 / DLG-601

export const commissionRatesFixtures = createFixtureCollection<CommissionRate>(() => [
  { categoryId: 'cat-chemia', category: 'Chemia gospodarcza', rate: 5, validFrom: '2026-01-01', status: 'ACTIVE', sellerCount: 9 },
  { categoryId: 'cat-opakowania', category: 'Opakowania i folie', rate: 4.5, validFrom: '2026-11-01', status: 'ACTIVE', sellerCount: 7 },
  { categoryId: 'cat-biuro', category: 'Artykuły biurowe', rate: 6, validFrom: '2026-01-01', status: 'ACTIVE', sellerCount: 5 },
  { categoryId: 'cat-bhp', category: 'Środki BHP', rate: 5.5, validFrom: '2026-12-01', status: 'SCHEDULED', previousRate: 5, sellerCount: 12 },
  { categoryId: 'cat-elektro', category: 'Elektronarzędzia', rate: 3.5, validFrom: '2026-01-01', status: 'ACTIVE', sellerCount: 4 },
]);

export const commissionRateChangesFixtures = createFixtureCollection<CommissionRateChange>(() => [
  { id: 'chg-3', category: 'Opakowania i folie', from: 5, to: 4.5, validFrom: '2026-11-01', by: 'Anna Zielińska', scheduled: false },
  { id: 'chg-2', category: 'Środki BHP', from: 5, to: 5.5, validFrom: '2026-12-01', by: null, scheduled: true },
  { id: 'chg-1', category: 'Elektronarzędzia', from: 4, to: 3.5, validFrom: '2026-01-01', by: 'Anna Zielińska', scheduled: false },
]);

// ---------------------------------------------------------------------------------------- SCR-604

export const bankTransfersFixtures = createFixtureCollection<BankTransfer>(() => [
  { id: 'tr-0412', bookedAt: '2026-11-20', senderAccount: 'PL61109010140000071219812874', senderName: 'Hurtownia Bracia Nowak', amount: '3000.00', suggestedInvoice: 'FV/2026/11/00133', status: 'TO_ASSIGN' },
  { id: 'tr-0413', bookedAt: '2026-11-20', senderAccount: 'PL27114020040000300201355387', senderName: 'Max-Bud sp. z o.o.', amount: '4120.00', suggestedInvoice: null, status: 'NO_MATCH' },
  { id: 'tr-0409', bookedAt: '2026-11-19', senderAccount: 'PL83102047950000980202341151', senderName: 'Delikatesy Centrum', amount: '12870.00', suggestedInvoice: 'FV/2026/11/00149', assignedInvoice: 'FV/2026/11/00149', status: 'ASSIGNED' },
]);

export const bankTransferStatsFixture: BankTransferStats = {
  lastImportAt: '2026-11-21T06:00:00+01:00',
  assigned7d: 40,
  assigned7dAmount: '173540.00',
  overpayments: 1,
  overpaymentsAmount: '120.00',
  unassignedDelta: -3,
};

/** Open invoices a transfer can be matched with (the assign dialog's options). */
export const OPEN_INVOICES = [
  { number: 'FV/2026/11/00133', buyer: 'Hurtownia Bracia Nowak', gross: '3000.00' },
  { number: 'FV/2026/11/00138', buyer: 'Max-Bud sp. z o.o.', gross: '4120.00' },
  { number: 'FV/2026/11/00141', buyer: 'Bud-Mix Radom', gross: '6150.00' },
] as const;

// ---------------------------------------------------------------------------------------- SCR-608

export const manualRefundsFixtures = createFixtureCollection<ManualRefund>(() => [
  { id: 'zw-0012', number: 'ZW/2026/11/0012', basis: 'SPR/2026/11/0007', basisKind: 'DISPUTE', buyerName: 'Hurtownia Bracia Nowak', amount: '94.71', cardLast4: '4242', status: 'TO_DO' },
  { id: 'zw-0011', number: 'ZW/2026/11/0011', basis: 'ZAM/2026/11/0146', basisKind: 'CANCELLED_ORDER', buyerName: 'Bud-Mix Radom', amount: '6150.00', cardLast4: '1881', status: 'TO_DO' },
  { id: 'zw-0009', number: 'ZW/2026/11/0009', basis: 'SPR/2026/11/0004', basisKind: 'DISPUTE', buyerName: 'Delikatesy Centrum', amount: '212.40', cardLast4: '0077', status: 'REFUNDED', refundedAt: '2026-11-18T13:10:00+01:00' },
]);

// ---------------------------------------------------------------------------------- SCR-605 / SCR-606

const FIGMA_FACTORS: RiskScoreFactor[] = [
  { label: 'Opóźnienia płatności 90 dni', points: 18 },
  { label: 'Wartość zamówienia > 3× średnia', points: 14 },
  { label: 'Nowy adres dostawy', points: 8 },
  { label: 'Historia 26 mies.', points: -6 },
];

const FIGMA_FACTOR_ROWS: RiskFactorRow[] = [
  { factor: 'Historia płatności (90 dni)', value: '2 z 9 faktur po terminie', impact: -22 },
  { factor: 'Wiek konta', value: '14 mies.', impact: 8 },
  { factor: 'KYB', value: 'zweryfikowana · KRS', impact: 10 },
  { factor: 'Kwota zamówienia', value: '48 300 zł (śr. 11 200 zł)', impact: -18 },
  { factor: 'Spory (180 dni)', value: '1 rozstrzygnięty', impact: -4 },
];

function seedReviews(): RiskReview[] {
  return [
    {
      id: 'ZAM/2026/11/0151',
      orderId: 'ZAM/2026/11/0151',
      orderNumber: 'ZAM/2026/11/0151',
      buyer: { companyId: 'cmp-maxbud', name: 'Max-Bud sp. z o.o.', nip: '1182124490', tier: 'D', score: 78, creditLimit: '30000.00', debt: '4120.00', paymentMethod: 'przelew 14 dni' },
      sellerName: 'PakSerwis sp. z o.o.',
      amountGross: '48300.00',
      rules: [
        { code: 'R3', label: 'kwota > 3× średnia', detail: '48 300 zł vs 11 200 zł', severity: 'CRITICAL' },
        { code: 'R6', label: 'opóźnienia płatności', detail: '2 faktury > 7 dni', severity: 'HIGH' },
      ],
      factors: FIGMA_FACTORS,
      factorRows: FIGMA_FACTOR_ROWS,
      heldAt: minutesAgo(168),
      status: 'PENDING',
      source: 'seed',
    },
    {
      id: 'ZAM/2026/11/0149',
      orderId: 'ZAM/2026/11/0149',
      orderNumber: 'ZAM/2026/11/0149',
      buyer: { companyId: 'cmp-delikatesy', name: 'Delikatesy Centrum', nip: '5260250995', tier: 'C', score: 64, creditLimit: '15000.00', debt: '0.00', paymentMethod: 'karta' },
      sellerName: 'ChemPol S.A.',
      amountGross: '12870.00',
      rules: [{ code: 'R2', label: 'nowy kupujący < 30 dni', detail: 'konto od 9 dni · zamówienie > 10 000 zł', severity: 'HIGH' }],
      factors: [
        { label: 'Wiek konta 9 dni', points: 22 },
        { label: 'Wartość zamówienia > 10 000 zł', points: 14 },
        { label: 'KYB zweryfikowana', points: -6 },
      ],
      factorRows: [
        { factor: 'Wiek konta', value: '9 dni', impact: -22 },
        { factor: 'KYB', value: 'zweryfikowana · CEIDG', impact: 6 },
        { factor: 'Kwota zamówienia', value: '12 870 zł (brak historii)', impact: -14 },
      ],
      heldAt: minutesAgo(80),
      status: 'PENDING',
      source: 'seed',
    },
    {
      id: 'ZAM/2026/11/0146',
      orderId: 'ZAM/2026/11/0146',
      orderNumber: 'ZAM/2026/11/0146',
      buyer: { companyId: 'cmp-budmix', name: 'Bud-Mix Radom', nip: '7962871437', tier: 'D', score: 81, creditLimit: '10000.00', debt: '2860.00', paymentMethod: 'przelew 7 dni' },
      sellerName: 'ChemPol S.A.',
      amountGross: '6150.00',
      rules: [{ code: 'R7', label: 'zmiana IBAN < 7 dni', detail: 'rachunek zmieniony 18.11.2026', severity: 'CRITICAL' }],
      factors: [
        { label: 'Zmiana rachunku bankowego', points: 24 },
        { label: 'Opóźnienia płatności 90 dni', points: 16 },
        { label: 'Historia 11 mies.', points: -4 },
      ],
      factorRows: [
        { factor: 'Historia płatności (90 dni)', value: '3 z 7 faktur po terminie', impact: -16 },
        { factor: 'Zmiana IBAN', value: '18.11.2026', impact: -24 },
        { factor: 'Wiek konta', value: '11 mies.', impact: 4 },
      ],
      heldAt: minutesAgo(265),
      status: 'PENDING',
      source: 'seed',
    },
  ];
}

export const riskReviewsFixtures = createFixtureCollection<RiskReview>(seedReviews);

export const riskQueueStatsFixture: RiskQueueStats = {
  medianDecisionMinutes: 110,
  medianDeltaMinutes: -20,
  approved7d: 31,
  decided7d: 36,
};

/** Tier D gross ceiling (vault 36 §4 R2: 100 000 / 40 000 / 15 000 / 5 000 PLN). */
const TIER_D_CEILING = 5000;

/**
 * PF-09: an order the buyer placed while the risk scenario is on (`riskReview: true`, still SUBMITTED) is held
 * for manual review — mirror it into the queue once. Tier D → R1; above the tier D ceiling also R2.
 */
export function syncOrderReviews(): void {
  for (const order of purchaseOrdersFixtures.all()) {
    if (!order.riskReview || order.status !== 'SUBMITTED') continue;
    if (riskReviewsFixtures.find((r) => r.orderId === order.id)) continue;
    const gross = Number(order.totalGross);
    riskReviewsFixtures.upsert(
      {
        id: order.id,
        orderId: order.id,
        orderNumber: order.number,
        buyer: {
          companyId: 'cmp-nowak',
          name: BUYER_COMPANY,
          nip: '7792433421',
          tier: 'D',
          score: 78,
          creditLimit: '20000.00',
          debt: '3000.00',
          paymentMethod: 'karta lub przelew',
        },
        sellerName: order.seller.name,
        amountGross: order.totalGross,
        rules: [
          { code: 'R1', label: 'tier kupującego D', detail: 'wynik 78 / 100', severity: 'CRITICAL' },
          ...(gross > TIER_D_CEILING
            ? [{ code: 'R2', label: 'kwota ponad limit tieru D', detail: `${Math.round(gross).toLocaleString('pl-PL')} zł vs 5 000 zł`, severity: 'HIGH' as const }]
            : []),
        ],
        factors: [
          { label: 'Opóźnienia płatności 90 dni', points: 18 },
          { label: 'Ekspozycja: nieopłacone zamówienia', points: 12 },
          { label: 'Historia 26 mies.', points: -6 },
        ],
        factorRows: [
          { factor: 'Historia płatności (90 dni)', value: '2 z 9 faktur po terminie', impact: -18 },
          { factor: 'Nieopłacone zamówienia', value: '3 000 zł', impact: -12 },
          { factor: 'Wiek konta', value: '26 mies.', impact: 6 },
        ],
        heldAt: order.placedAt,
        status: 'PENDING',
        source: 'order',
      },
      (r) => r.id
    );
  }
}

// ---------------------------------------------------------------------------------------- SCR-607

export const companyRiskFixtures = createFixtureCollection<CompanyRiskScore>(() => [
  { companyId: 'cmp-maxbud', name: 'Max-Bud sp. z o.o.', nip: '1182124490', buyerTier: 'D', kyb: 'LOW', sellerScore: null, scoreChange: { from: 38, to: 32 }, isNew: false, updatedAt: '2026-11-18' },
  { companyId: 'cmp-delikatesy', name: 'Delikatesy Centrum', nip: '5260250995', buyerTier: 'C', kyb: 'MEDIUM', sellerScore: null, scoreChange: null, isNew: true, updatedAt: '2026-11-14' },
  { companyId: 'cmp-nowak', name: 'Hurtownia Bracia Nowak sp. j.', nip: '7792433421', buyerTier: 'A', kyb: 'LOW', sellerScore: null, scoreChange: { from: 88, to: 91 }, isNew: false, updatedAt: '2026-11-02' },
  { companyId: 'cmp-chempol', name: 'ChemPol S.A.', nip: '5252248481', buyerTier: 'A', kyb: 'LOW', sellerScore: 94, scoreChange: null, isNew: false, updatedAt: '2026-10-30' },
  { companyId: 'cmp-budmix', name: 'Bud-Mix Radom', nip: '7962871437', buyerTier: 'D', kyb: 'HIGH', sellerScore: null, scoreChange: { from: 51, to: 29 }, isNew: false, updatedAt: '2026-11-20' },
]);
