import { createFixtureCollection } from '@/api/fixture-store';

import type { CompanyStaffMember, PlatformCompany } from './companies-types';

/**
 * Seed = Figma SCR-721 (111:6876) rows + SCR-722 (111:7264, Max-Bud). Ids are the ones the finance / risk
 * screens link to (cmp-nowak, cmp-chempol, cmp-maxbud, cmp-budmix, cmp-delikatesy) and the KYB cases use
 * (api/platform/fixtures.ts: KYB-2026-0141 Nowak, 0142 Folmax, 0129 Delikatesy, 0118 PakSerwis).
 * Dispute counts are not stored — the queries derive them from the shared dispute store.
 */
const staff = (rows: Array<[string, string, string | null]>): CompanyStaffMember[] =>
  rows.map(([name, role, lastLoginAt], i) => ({ id: `st-${i + 1}-${name.split(' ')[1]?.toLowerCase() ?? i}`, name, role, lastLoginAt }));

type Seed = Omit<PlatformCompany, 'disputesTotal' | 'disputesOpen'>;

function seed(): Seed[] {
  return [
    {
      id: 'cmp-nowak',
      name: 'Hurtownia Bracia Nowak sp. j.',
      nip: '5251184207',
      krs: '0000287455',
      city: 'Warszawa',
      capabilities: ['BUY'],
      kybStatus: 'VERIFIED',
      kybRisk: 'LOW',
      kybCheckedAt: '2026-10-14T10:20:00+02:00',
      reverifyAt: '2027-10-14',
      buyerTier: 'A',
      buyerScore: 91,
      sellerScore: null,
      orders90d: 42,
      ordersInReview: 0,
      kybCaseId: 'KYB-2026-0141',
      staff: staff([
        ['Anna Kowalska', 'OWN', '2026-11-21T08:40:00+01:00'],
        ['Marek Nowak', 'BUY', '2026-11-21T07:55:00+01:00'],
        ['Iwona Grab', 'CFN', '2026-11-19T14:02:00+01:00'],
      ]),
      kybHistory: [
        { id: 'h1', kind: 'VERIFIED', at: '2026-10-14T10:20:00+02:00', by: 'Ewa Dąbrowska', capabilities: ['BUY'] },
        { id: 'h2', kind: 'SUBMITTED', at: '2026-10-12T09:00:00+02:00' },
      ],
    },
    {
      id: 'cmp-chempol',
      name: 'ChemPol S.A.',
      nip: '8510203314',
      krs: '0000114822',
      city: 'Szczecin',
      capabilities: ['SELL', 'BUY'],
      kybStatus: 'VERIFIED',
      kybRisk: 'LOW',
      kybCheckedAt: '2026-03-02T11:00:00+01:00',
      reverifyAt: '2027-03-02',
      buyerTier: 'A',
      buyerScore: 88,
      sellerScore: 94,
      orders90d: 318,
      ordersInReview: 0,
      staff: staff([
        ['Krzysztof Wiśniewski', 'OWN', '2026-11-20T16:10:00+01:00'],
        ['Agnieszka Lis', 'SAL', '2026-11-21T09:02:00+01:00'],
        ['Robert Kamiński', 'WOP', '2026-11-21T06:30:00+01:00'],
      ]),
      kybHistory: [
        { id: 'h1', kind: 'VERIFIED', at: '2026-03-02T11:00:00+01:00', by: 'Ewa Dąbrowska', capabilities: ['SELL', 'BUY'] },
        { id: 'h2', kind: 'SUBMITTED', at: '2026-02-27T13:30:00+01:00' },
      ],
    },
    {
      id: 'cmp-maxbud',
      name: 'Max-Bud sp. z o.o.',
      nip: '1182124490',
      krs: '0000412233',
      city: 'Radom',
      capabilities: ['BUY'],
      kybStatus: 'REVERIFICATION_DUE',
      kybRisk: 'LOW',
      kybCheckedAt: '2025-11-30T12:00:00+01:00',
      reverifyAt: '2026-11-30',
      buyerTier: 'D',
      buyerScore: 32,
      sellerScore: null,
      orders90d: 14,
      ordersInReview: 1,
      staff: staff([
        ['Tomasz Kowal', 'OWN', '2026-11-21T08:12:00+01:00'],
        ['Ewa Sowa', 'BUY', '2026-11-20T15:40:00+01:00'],
        ['Jan Lis', 'CFN', '2026-11-18T10:02:00+01:00'],
      ]),
      kybHistory: [
        { id: 'h1', kind: 'REVERIFICATION_REQUIRED', at: '2026-10-31T09:00:00+01:00', dueAt: '2026-11-30', open: true },
        { id: 'h2', kind: 'VERIFIED', at: '2025-11-30T12:00:00+01:00', by: 'Anna Zielińska', capabilities: ['BUY'] },
        { id: 'h3', kind: 'SUBMITTED', at: '2025-11-28T10:00:00+01:00' },
      ],
    },
    {
      id: 'cmp-budmix',
      name: 'Bud-Mix Radom',
      nip: '7962401138',
      city: 'Radom',
      capabilities: ['BUY'],
      kybStatus: 'VERIFIED',
      kybRisk: 'HIGH',
      kybCheckedAt: '2026-05-06T10:00:00+02:00',
      reverifyAt: null,
      buyerTier: 'D',
      buyerScore: 29,
      sellerScore: null,
      orders90d: 6,
      ordersInReview: 0,
      staff: staff([
        ['Zbigniew Mróz', 'OWN', '2026-11-12T11:20:00+01:00'],
        ['Halina Mróz', 'CFN', '2026-11-10T09:45:00+01:00'],
      ]),
      kybHistory: [
        { id: 'h1', kind: 'BLOCKED', at: '2026-11-20T16:40:12+01:00', by: 'system', note: 'Zaległe płatności — 3 faktury po terminie' },
        { id: 'h2', kind: 'VERIFIED', at: '2026-05-06T10:00:00+02:00', by: 'Piotr Mazur', capabilities: ['BUY'] },
        { id: 'h3', kind: 'SUBMITTED', at: '2026-05-04T08:00:00+02:00' },
      ],
      block: {
        reason: 'PAYMENT_ARREARS',
        note: 'Zaległe płatności — 3 faktury po terminie.',
        blockedAt: '2026-11-20T16:40:12+01:00',
        blockedBy: 'system',
      },
    },
    {
      id: 'cmp-pakserwis',
      name: 'PakSerwis sp. z o.o.',
      nip: '7792335601',
      krs: '0000356120',
      city: 'Poznań',
      capabilities: ['SELL'],
      kybStatus: 'VERIFIED',
      kybRisk: 'LOW',
      kybCheckedAt: '2026-06-11T10:00:00+02:00',
      reverifyAt: '2027-06-11',
      buyerTier: 'B',
      buyerScore: 74,
      sellerScore: 81,
      orders90d: 96,
      ordersInReview: 0,
      kybCaseId: 'KYB-2026-0118',
      staff: staff([
        ['Łukasz Pawlak', 'OWN', '2026-11-21T07:15:00+01:00'],
        ['Magda Zając', 'SAL', '2026-11-21T08:48:00+01:00'],
      ]),
      kybHistory: [
        { id: 'h1', kind: 'VERIFIED', at: '2026-06-11T10:00:00+02:00', by: 'Ewa Dąbrowska', capabilities: ['SELL'] },
        { id: 'h2', kind: 'SUBMITTED', at: '2026-06-09T12:00:00+02:00' },
      ],
    },
    {
      id: 'cmp-delikatesy',
      name: 'Delikatesy Centrum',
      nip: '5260250995',
      city: 'Łódź',
      capabilities: ['BUY'],
      kybStatus: 'PENDING',
      kybRisk: 'MEDIUM',
      kybCheckedAt: null,
      reverifyAt: null,
      buyerTier: 'C',
      buyerScore: 64,
      sellerScore: null,
      orders90d: 9,
      ordersInReview: 1,
      kybCaseId: 'KYB-2026-0129',
      staff: staff([['Katarzyna Lewandowska', 'OWN', '2026-11-21T10:30:00+01:00']]),
      kybHistory: [{ id: 'h1', kind: 'SUBMITTED', at: '2026-11-19T15:00:00+01:00' }],
    },
    {
      id: 'cmp-folmax',
      name: 'Folmax sp. z o.o.',
      nip: '7270021895',
      city: 'Łódź',
      capabilities: ['SELL'],
      kybStatus: 'PENDING',
      kybRisk: 'MEDIUM',
      kybCheckedAt: null,
      reverifyAt: null,
      buyerTier: null,
      buyerScore: null,
      sellerScore: null,
      orders90d: 0,
      ordersInReview: 0,
      kybCaseId: 'KYB-2026-0142',
      staff: staff([['Sebastian Olszewski', 'OWN', '2026-11-21T09:12:00+01:00']]),
      kybHistory: [{ id: 'h1', kind: 'SUBMITTED', at: '2026-11-21T08:30:00+01:00' }],
    },
  ];
}

export const companiesFixtures = createFixtureCollection<Seed>(seed);
export type CompanySeed = Seed;
