import { createFixtureCollection } from '@/api/fixture-store';

import type {
  AuditEntry,
  CategoryShares,
  GmvOutcomePoint,
  GmvTrendPoint,
  NewCompaniesPoint,
  PlatformKpis,
  PlatformSettings,
  PlatformStaffMember,
  SellerScoreRow,
} from './admin-ops-types';

// TODO(api): svc-audit `/api/v1/audit/entries`, svc-analytics `/api/v1/analytics/platform/*`, svc-users
// `/api/v1/platform/staff*` and the config read model `/api/v1/platform/settings` are documented (vault 82 / 37)
// but not implemented yet — fixture data from the Figma frames SCR-725, SCR-726, SCR-731, SCR-732.

// ------------------------------------------------------------------------------------------- SCR-725

export const auditEntriesFixtures = createFixtureCollection<AuditEntry>(() => [
  { id: 'aud-0108', at: '2026-11-21T09:14:02+01:00', actor: 'Anna Zielińska', role: 'MOD', action: 'risk.review.approve', object: 'ZAM/2026/11/0151', correlationId: 'c7f2-91ab-4e10' },
  { id: 'aud-0107', at: '2026-11-21T08:55:40+01:00', actor: 'Piotr Mazur', role: 'VER', action: 'kyb.case.request_info', object: 'KYB/2026/11/0042', correlationId: 'a21d-0c77-4b8e' },
  { id: 'aud-0106', at: '2026-11-21T08:31:19+01:00', actor: 'Ewa Dąbrowska', role: 'FIN', action: 'commission.rate.schedule', object: 'Środki BHP', correlationId: '9be4-31f0-77c2' },
  { id: 'aud-0105', at: '2026-11-20T17:02:55+01:00', actor: 'Anna Zielińska', role: 'MOD', action: 'dispute.resolve', object: 'SPR/2026/11/0007', correlationId: '4d0a-88e1-02f9' },
  { id: 'aud-0104', at: '2026-11-20T16:40:12+01:00', actor: 'system', role: null, action: 'company.block', object: 'Bud-Mix Radom', correlationId: 'e6c3-5a2b-1d84' },
  { id: 'aud-0103', at: '2026-11-12T11:20:07+01:00', actor: 'Joanna Wrona', role: 'ADM', action: 'staff.invite', object: 'k.bak@nexlify.pl', correlationId: '7a10-c4d2-9e35' },
  { id: 'aud-0102', at: '2026-11-10T14:05:48+01:00', actor: 'Ewa Dąbrowska', role: 'VER', action: 'kyb.case.approve', object: 'PakSerwis sp. z o.o.', correlationId: '31be-07f4-a6c1' },
  { id: 'aud-0101', at: '2026-11-04T09:47:33+01:00', actor: 'Tomasz Lis', role: 'FIN', action: 'refund.issue', object: 'ZW/2026/11/0009', correlationId: 'f05d-2e9a-48b7' },
]);

// ------------------------------------------------------------------------------------------- SCR-726

const KPIS_2026_11: PlatformKpis = {
  period: '2026-11',
  buyerSavings: '48210.00',
  savingsVsSoloPct: -32,
  fillRate: 0.76,
  fillDeltaPp: 5,
  otif: 0.952,
  otifDeltaPp: 0.8,
  deliveries: 612,
  co2AvoidedTonnes: 6.1,
  kmSaved: 9840,
  gmv: '1840000.00',
  gmvDeltaPct: 14,
  activeCompanies: 186,
  newCompanies: 12,
  insufficientData: false,
};

const KPIS_2026_10: PlatformKpis = {
  period: '2026-10',
  buyerSavings: '41870.00',
  savingsVsSoloPct: -29,
  fillRate: 0.71,
  fillDeltaPp: 2,
  otif: 0.944,
  otifDeltaPp: -0.3,
  deliveries: 571,
  co2AvoidedTonnes: 5.4,
  kmSaved: 8710,
  gmv: '1614000.00',
  gmvDeltaPct: 9,
  activeCompanies: 174,
  newCompanies: 9,
  insufficientData: false,
};

/** Early months: too few real events for fill / CO₂ (vault 82 SCR-726 S: KPI null). */
const KPIS_2026_09: PlatformKpis = {
  period: '2026-09',
  buyerSavings: '35120.00',
  savingsVsSoloPct: -27,
  fillRate: null,
  fillDeltaPp: null,
  otif: 0.938,
  otifDeltaPp: null,
  deliveries: 498,
  co2AvoidedTonnes: null,
  kmSaved: null,
  gmv: '1480000.00',
  gmvDeltaPct: null,
  activeCompanies: 165,
  newCompanies: 14,
  insufficientData: true,
};

export const platformKpisFixtures = createFixtureCollection<PlatformKpis>(() => [KPIS_2026_11, KPIS_2026_10, KPIS_2026_09]);

/** Months offered by the period picker (newest first). */
export const ANALYTICS_PERIODS = ['2026-11', '2026-10', '2026-09'] as const;

export const gmvOutcomeFixtures = createFixtureCollection<GmvOutcomePoint>(() => [
  { month: '2026-06', delivered: 36000, inTransit: 18000, undelivered: 6000 },
  { month: '2026-07', delivered: 48000, inTransit: 12000, undelivered: 7000 },
  { month: '2026-08', delivered: 42000, inTransit: 21000, undelivered: 5000 },
  { month: '2026-09', delivered: 66000, inTransit: 15000, undelivered: 9000 },
  { month: '2026-10', delivered: 54000, inTransit: 18000, undelivered: 6000 },
  { month: '2026-11', delivered: 78000, inTransit: 12000, undelivered: 4000 },
]);

export const categorySharesFixture: CategoryShares = {
  items: 1284,
  slices: [
    { key: 'packaging', label: 'Opakowania', share: 0.38 },
    { key: 'chemicals', label: 'Chemia', share: 0.24 },
    { key: 'food', label: 'Spożywcze', share: 0.18 },
    { key: 'bhp', label: 'BHP', share: 0.12 },
    { key: 'other', label: 'Inne', share: 0.08 },
  ],
};

export const sellerScoresFixtures = createFixtureCollection<SellerScoreRow>(() => [
  { companyId: 'cmp-chempol', name: 'ChemPol S.A.', score: 92, otif: 0.96, disputeRate: 0.014, orders90d: 214 },
  { companyId: 'cmp-folmax', name: 'Folmax sp. z o.o.', score: 88, otif: 0.94, disputeRate: 0, orders90d: 61 },
  { companyId: 'cmp-pakserwis', name: 'PakSerwis sp. z o.o.', score: null, otif: null, disputeRate: null, orders90d: 4 },
  { companyId: 'cmp-elektrohurt', name: 'Elektro-Hurt Kraków', score: 57, otif: 0.81, disputeRate: 0.049, orders90d: 39 },
]);

/** SCR-700 "GMV dzienne": 2026 vs 2025 per month (k PLN). */
export const gmvTrendFixture: GmvTrendPoint[] = [
  { month: '2026-06', current: 39000, previous: 22000 },
  { month: '2026-07', current: 50000, previous: 27000 },
  { month: '2026-08', current: 46000, previous: 31000 },
  { month: '2026-09', current: 67000, previous: 34000 },
  { month: '2026-10', current: 63000, previous: 43000 },
  { month: '2026-11', current: 81000, previous: 48000 },
];

/** SCR-700 "Nowe firmy": orders of newly registered companies per month. */
export const newCompaniesFixture: NewCompaniesPoint[] = [
  { month: '2026-06', count: 53000 },
  { month: '2026-07', count: 59000 },
  { month: '2026-08', count: 62000 },
  { month: '2026-09', count: 80000 },
  { month: '2026-10', count: 71000 },
  { month: '2026-11', count: 89000 },
];

// ------------------------------------------------------------------------------------------- SCR-731

export const platformStaffFixtures = createFixtureCollection<PlatformStaffMember>(() => [
  { id: 'stf-ewa', name: 'Ewa Dąbrowska', email: 'e.dabrowska@nexlify.pl', roles: ['VER', 'MOD'], status: 'ACTIVE', gender: 'female' },
  { id: 'stf-tomasz', name: 'Tomasz Lis', email: 't.lis@nexlify.pl', roles: ['FIN'], status: 'ACTIVE', gender: 'male' },
  { id: 'stf-joanna', name: 'Joanna Wrona', email: 'j.wrona@nexlify.pl', roles: ['ADM'], status: 'ACTIVE', gender: 'female' },
  { id: 'stf-krzysztof', name: 'Krzysztof Bąk', email: 'k.bak@nexlify.pl', roles: ['PLN', 'DSP'], status: 'INVITED', gender: 'male' },
]);

// ------------------------------------------------------------------------------------------- SCR-732

export const platformSettingsFixture: PlatformSettings = {
  tariff: { marginPct: 12, dShare: 0.5, expectedFill: 0.72, baseRatePerKm: '4.20', baseRatePerHour: '85.00' },
  risk: { r3AmountMultiplier: 3, r6OverdueInvoices: 2, r6OverdueDays: 7, r7IbanChangeDays: 7, reviewSlaHours: 4, autoCancelHours: 24 },
  commissions: { defaultRatePct: 5, minRatePct: 3.5, maxRatePct: 6, invoicingDay: 1 },
  operations: { orderCutoff: '14:00', vrpRun: '15:00', kybReverifyMonths: 12 },
};
