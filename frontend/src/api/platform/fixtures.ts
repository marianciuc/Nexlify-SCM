/**
 * Figma demo data for page 07 Platforma (SCR-711/712, SCR-701/702). SLA deadlines are relative to the
 * moment the store is seeded so the queue always shows "zostało 5 godz." etc.
 */
import { onFixtureEvents } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';

import type { CatalogCategoryOption, KybCase, KybRegistryCheck, ProductProposal } from './types';

const HOUR = 3600 * 1000;
const inHours = (h: number) => new Date(Date.now() + h * HOUR).toISOString();

const checked = '2026-11-18T11:40:00+01:00';

function registriesOk(nip: string, overrides: Partial<Record<KybRegistryCheck['registry'], Partial<KybRegistryCheck>>> = {}): KybRegistryCheck[] {
  const base: KybRegistryCheck[] = [
    {
      registry: 'VAT_WHITELIST',
      state: 'OK',
      fields: [
        { key: 'statusVat', value: 'Czynny' },
        { key: 'account', value: 'PL61 1090 … 2874', mono: true },
      ],
      checkedAt: checked,
    },
    {
      registry: 'REGON',
      state: 'OK',
      fields: [
        { key: 'status', value: 'Aktywny' },
        { key: 'pkd', value: '46.19.Z', mono: true },
      ],
      checkedAt: checked,
    },
    {
      registry: 'KRS',
      state: 'OK',
      fields: [
        { key: 'legalForm', value: 'Spółka jawna' },
        { key: 'representation', value: 'J. Nowak, P. Nowak' },
      ],
      checkedAt: checked,
    },
    {
      registry: 'VIES',
      state: 'OK',
      fields: [
        { key: 'vatEu', value: `PL${nip}`, mono: true },
        { key: 'validity', value: 'Ważny' },
      ],
      checkedAt: checked,
    },
  ];
  return base.map((r) => ({ ...r, ...overrides[r.registry] }));
}

const seedCases = (): KybCase[] => [
  {
    id: 'KYB-2026-0141',
    companyId: 'cmp-nowak',
    companyName: 'Hurtownia Bracia Nowak sp. j.',
    shortName: 'Hurtownia Bracia Nowak',
    nip: '5261042837',
    requestedCapabilities: ['BUY'],
    type: 'INITIAL',
    status: 'PENDING',
    submittedAt: '2026-11-15T08:12:00+01:00',
    slaDueAt: inHours(5.2),
    iban: 'PL61109010140000071219812874',
    ibanWhitelisted: true,
    representatives: ['J. Nowak', 'P. Nowak'],
    registries: registriesOk('5261042837'),
    documents: [
      { id: 'doc-krs', type: 'KRS_EXTRACT', status: 'done', fileName: 'KRS_odpis_2026.pdf' },
      { id: 'doc-regon', type: 'NIP_REGON', status: 'done', fileName: 'REGON.pdf' },
      { id: 'doc-poa', type: 'POWER_OF_ATTORNEY', status: 'rejected', fileName: 'pelnomocnictwo.pdf', note: 'Brak podpisu kwalifikowanego — prześlij ponownie' },
      { id: 'doc-bank', type: 'BANK_CONFIRMATION', status: 'missing', note: 'Wymagane do płatności odroczonych' },
    ],
    riskFactors: [
      { code: 'MANAGEMENT_CHANGE', label: 'Zmiana zarządu < 6 mies.', points: 12 },
      { code: 'LOW_CAPITAL', label: 'Kapitał zakładowy < 50 tys. zł', points: 7 },
      { code: 'IBAN_WHITELISTED', label: 'Rachunek na białej liście VAT', points: -7 },
      { code: 'ACTIVE_VAT', label: 'Aktywny VAT, VIES OK', points: 0 },
    ],
  },
  {
    id: 'KYB-2026-0142',
    companyId: 'cmp-folmax',
    companyName: 'Folmax sp. z o.o.',
    shortName: 'Folmax',
    nip: '7270021895',
    requestedCapabilities: ['BUY', 'SELL'],
    type: 'INITIAL',
    status: 'PENDING',
    submittedAt: '2026-11-16T14:30:00+01:00',
    slaDueAt: inHours(21.3),
    iban: 'PL27114020040000300201355387',
    ibanWhitelisted: false,
    representatives: ['A. Wróbel'],
    registries: registriesOk('7270021895', {
      VAT_WHITELIST: {
        state: 'Mismatch',
        fields: [
          { key: 'statusVat', value: 'Czynny' },
          { key: 'account', value: 'PL27 1140 … 5387', mono: true, mismatch: true },
        ],
      },
      KRS: {
        fields: [
          { key: 'legalForm', value: 'Sp. z o.o.' },
          { key: 'representation', value: 'A. Wróbel' },
        ],
      },
    }),
    documents: [
      { id: 'doc-krs', type: 'KRS_EXTRACT', status: 'done', fileName: 'KRS_Folmax.pdf' },
      { id: 'doc-regon', type: 'NIP_REGON', status: 'done', fileName: 'REGON_Folmax.pdf' },
      { id: 'doc-poa', type: 'POWER_OF_ATTORNEY', status: 'done', fileName: 'pelnomocnictwo_Folmax.pdf' },
      { id: 'doc-bank', type: 'BANK_CONFIRMATION', status: 'missing', note: 'Wymagane do płatności odroczonych' },
    ],
    riskFactors: [
      { code: 'IBAN_NOT_WHITELISTED', label: 'Rachunek spoza białej listy', points: 30 },
      { code: 'MANAGEMENT_CHANGE', label: 'Zmiana zarządu < 6 mies.', points: 12 },
      { code: 'ACTIVE_VAT', label: 'Aktywny VAT, VIES OK', points: 0 },
    ],
  },
  {
    id: 'KYB-2026-0129',
    companyId: 'cmp-delikatesy',
    companyName: 'Delikatesy Centrum Łódź',
    shortName: 'Delikatesy Centrum Łódź',
    nip: '7251884012',
    requestedCapabilities: ['BUY'],
    type: 'REVERIFICATION',
    status: 'REVERIFICATION_DUE',
    submittedAt: '2026-11-12T09:05:00+01:00',
    slaDueAt: inHours(50),
    iban: 'PL10105000997603123456789123',
    ibanWhitelisted: true,
    representatives: ['M. Kaczmarek'],
    registries: registriesOk('7251884012', {
      KRS: {
        state: 'Unavailable',
        fields: [
          { key: 'legalForm', value: null },
          { key: 'representation', value: null },
        ],
        checkedAt: inHours(-0.3),
      },
    }),
    documents: [
      { id: 'doc-krs', type: 'KRS_EXTRACT', status: 'done', fileName: 'KRS_Delikatesy.pdf' },
      { id: 'doc-regon', type: 'NIP_REGON', status: 'done', fileName: 'REGON_Delikatesy.pdf' },
      { id: 'doc-poa', type: 'POWER_OF_ATTORNEY', status: 'done', fileName: 'pelnomocnictwo.pdf' },
      { id: 'doc-bank', type: 'BANK_CONFIRMATION', status: 'done', fileName: 'potwierdzenie_rachunku.pdf' },
    ],
    riskFactors: [
      { code: 'REGISTRY_UNAVAILABLE', label: 'Rejestr niedostępny (KRS)', points: 15 },
      { code: 'ACTIVE_VAT', label: 'Aktywny VAT, VIES OK', points: 0 },
    ],
  },
  {
    id: 'KYB-2026-0137',
    companyId: 'cmp-transbud',
    companyName: 'TransBud Kraków sp. z o.o.',
    shortName: 'TransBud Kraków',
    nip: '6772319044',
    requestedCapabilities: ['BUY'],
    type: 'INITIAL',
    status: 'PENDING',
    submittedAt: '2026-11-14T11:20:00+01:00',
    slaDueAt: inHours(-3.1),
    iban: 'PL83102028920000550200123456',
    ibanWhitelisted: true,
    representatives: ['K. Zieliński'],
    registries: registriesOk('6772319044', {
      KRS: {
        state: 'Mismatch',
        fields: [
          { key: 'legalForm', value: 'Sp. z o.o. w likwidacji', mismatch: true },
          { key: 'representation', value: 'R. Lis (likwidator)', mismatch: true },
        ],
      },
    }),
    documents: [
      { id: 'doc-krs', type: 'KRS_EXTRACT', status: 'done', fileName: 'KRS_TransBud.pdf' },
      { id: 'doc-regon', type: 'NIP_REGON', status: 'done', fileName: 'REGON_TransBud.pdf' },
      { id: 'doc-poa', type: 'POWER_OF_ATTORNEY', status: 'rejected', fileName: 'pelnomocnictwo.pdf', note: 'Wnioskodawca nie figuruje w KRS' },
      { id: 'doc-bank', type: 'BANK_CONFIRMATION', status: 'done', fileName: 'rachunek.pdf' },
    ],
    riskFactors: [
      { code: 'LIQUIDATION_OR_INSOLVENCY', label: 'Otwarta likwidacja (KRS)', points: 100 },
      { code: 'NOT_REPRESENTATIVE', label: 'Reprezentant spoza KRS', points: 30 },
    ],
    blockingFlag: { code: 'LIQUIDATION_OR_INSOLVENCY', detail: 'firma w likwidacji (KRS)' },
  },
  {
    id: 'KYB-2026-0118',
    companyId: 'cmp-pakserwis',
    companyName: 'PakSerwis sp. z o.o.',
    shortName: 'PakSerwis',
    nip: '7792401135',
    requestedCapabilities: ['BUY', 'SELL'],
    type: 'INITIAL',
    status: 'VERIFIED',
    submittedAt: '2026-11-10T10:00:00+01:00',
    slaDueAt: '2026-11-11T10:00:00+01:00',
    iban: 'PL49124010371111001012345678',
    ibanWhitelisted: true,
    representatives: ['T. Kowalczyk'],
    registries: registriesOk('7792401135', {
      KRS: {
        fields: [
          { key: 'legalForm', value: 'Sp. z o.o.' },
          { key: 'representation', value: 'T. Kowalczyk' },
        ],
      },
    }),
    documents: [
      { id: 'doc-krs', type: 'KRS_EXTRACT', status: 'done', fileName: 'KRS_PakSerwis.pdf' },
      { id: 'doc-regon', type: 'NIP_REGON', status: 'done', fileName: 'REGON_PakSerwis.pdf' },
      { id: 'doc-poa', type: 'POWER_OF_ATTORNEY', status: 'done', fileName: 'pelnomocnictwo.pdf' },
      { id: 'doc-bank', type: 'BANK_CONFIRMATION', status: 'done', fileName: 'rachunek.pdf' },
    ],
    riskFactors: [{ code: 'ACTIVE_VAT', label: 'Aktywny VAT, VIES OK', points: 0 }],
    decision: { capabilities: ['BUY', 'SELL'], tier: 'LOW', reverifyAt: '2027-11-10', decidedAt: '2026-11-10T14:22:00+01:00' },
  },
];

export const kybCasesFixtures = createFixtureCollection<KybCase>(seedCases);

/** 7-day counters that decisions in this session add to (KPI cards of SCR-711). */
export const kybStatsFixtures = createFixtureCollection(() => [
  { id: 'kyb', verified7d: 38, verifiedDeltaPct: 12, rejected7d: 3, rejectedDelta: -1, medianMinutes: 220, medianDeltaPct: -18 },
]);

// ----------------------------------------------------------------------------------------- moderation

const seedProposals = (): ProductProposal[] => [
  {
    id: 'PRP-2026-0187',
    name: 'ChemPol Odtłuszczacz przemysłowy Pro 10 l',
    gtin: '5907712000425',
    sellerName: 'ChemPol S.A.',
    sellerScore: 92,
    status: 'PROVISIONAL_CREATED',
    duplicateScore: 0.78,
    salesCount: 6,
    activeOffers: 1,
    ordersInProgress: 0,
    onSaleSince: '2026-11-15T10:42:00+01:00',
    submittedAt: '2026-11-15T10:42:00+01:00',
    slaDueAt: inHours(44),
    brand: 'ChemPol',
    categoryId: 'cat-chem-clean',
    categoryPath: ['Chemia', 'Środki czyszczące'],
    unit: 'szt. (kanister 10 l)',
    palletQty: 60,
    sdsAttached: true,
    attributes: { volumeL: '10', ph: '12.5', weightKg: '11.2' },
    candidates: [
      {
        productId: 'MP-000418',
        name: 'Środek czyszczący ChemPol Pro 5 l',
        gtin: '5907712000418',
        similarity: 0.78,
        attributes: { volumeL: '5', ph: '12.5', weightKg: '5.6' },
      },
      {
        productId: 'MP-000401',
        name: 'ChemPol Odtłuszczacz Pro 1 l',
        gtin: '5907712000401',
        similarity: 0.71,
        attributes: { volumeL: '1', ph: '12.5', weightKg: '1.2' },
        mergeCycle: true,
      },
    ],
    photos: [{ fileName: 'odtluszczacz_pro10_front.jpg', sizeMb: '1.8' }],
  },
  {
    id: 'PRP-2026-0191',
    name: 'Taśma pakowa 50 mm × 66 m, przezroczysta',
    gtin: '5901234567036',
    sellerName: 'PakSerwis sp. z o.o.',
    sellerScore: 81,
    status: 'IN_REVIEW',
    duplicateScore: 0.93,
    salesCount: null,
    activeOffers: 0,
    ordersInProgress: 0,
    onSaleSince: null,
    submittedAt: '2026-11-17T09:15:00+01:00',
    slaDueAt: inHours(49),
    brand: 'PakSerwis',
    categoryId: 'cat-pack-tape',
    categoryPath: ['Opakowania', 'Taśmy'],
    unit: 'szt. (rolka)',
    palletQty: 1440,
    sdsAttached: false,
    attributes: { volumeL: null, ph: null, weightKg: '0.29' },
    candidates: [
      {
        productId: 'MP-000233',
        name: 'Taśma pakowa 48 mm × 66 m, przezroczysta',
        gtin: '5901234567029',
        similarity: 0.93,
        attributes: { volumeL: null, ph: null, weightKg: '0.28' },
      },
    ],
    photos: [{ fileName: 'tasma_50x66.jpg', sizeMb: '0.9' }],
  },
  {
    id: 'PRP-2026-0193',
    name: 'Folia stretch czarna 23 µm, 500 mm',
    gtin: '5901234123488',
    sellerName: 'Folmax sp. z o.o.',
    sellerScore: 74,
    status: 'IN_REVIEW',
    duplicateScore: 0.41,
    salesCount: null,
    activeOffers: 0,
    ordersInProgress: 0,
    onSaleSince: null,
    submittedAt: '2026-11-17T13:40:00+01:00',
    slaDueAt: inHours(49.5),
    brand: 'Folmax',
    categoryId: 'cat-pack-film',
    categoryPath: ['Opakowania', 'Folie'],
    unit: 'szt. (rolka 2,4 kg)',
    palletQty: 240,
    sdsAttached: false,
    attributes: { volumeL: null, ph: null, weightKg: '2.4' },
    candidates: [
      {
        productId: 'MP-000310',
        name: 'Folia stretch transparentna 23 µm, 500 mm',
        gtin: '5901234123471',
        similarity: 0.41,
        attributes: { volumeL: null, ph: null, weightKg: '2.4' },
      },
    ],
    photos: [{ fileName: 'stretch_black.jpg', sizeMb: '1.2' }],
  },
  {
    id: 'PRP-2026-0179',
    name: 'Rękawice nitrylowe XL, 100 szt.',
    gtin: '5906660102255',
    sellerName: 'Med-Hurt sp. z o.o.',
    sellerScore: 88,
    status: 'PROVISIONAL_CREATED',
    duplicateScore: 0.52,
    salesCount: 14,
    activeOffers: 2,
    ordersInProgress: 3,
    onSaleSince: '2026-11-12T08:00:00+01:00',
    submittedAt: '2026-11-12T08:00:00+01:00',
    slaDueAt: inHours(-3.2),
    brand: 'Med-Hurt',
    categoryId: 'cat-bhp-gloves',
    categoryPath: ['BHP', 'Rękawice'],
    unit: 'opak. (100 szt.)',
    palletQty: 600,
    sdsAttached: false,
    attributes: { volumeL: null, ph: null, weightKg: '0.65' },
    candidates: [
      {
        productId: 'MP-000512',
        name: 'Rękawice nitrylowe L, 100 szt.',
        gtin: '5906660102248',
        similarity: 0.52,
        attributes: { volumeL: null, ph: null, weightKg: '0.62' },
      },
    ],
    photos: [{ fileName: 'rekawice_xl.jpg', sizeMb: '0.7' }],
  },
];

export const proposalsFixtures = createFixtureCollection<ProductProposal>(seedProposals);

export const moderationStatsFixtures = createFixtureCollection(() => [{ id: 'moderation', approved7d: 23, linked7d: 5 }]);

export const catalogCategoryOptions: CatalogCategoryOption[] = [
  { id: 'cat-chem-clean', path: ['Chemia', 'Środki czyszczące'] },
  { id: 'cat-chem-degrease', path: ['Chemia', 'Odtłuszczacze'] },
  { id: 'cat-pack-tape', path: ['Opakowania', 'Taśmy'] },
  { id: 'cat-pack-film', path: ['Opakowania', 'Folie'] },
  { id: 'cat-bhp-gloves', path: ['BHP', 'Rękawice'] },
];

// ----------------------------------------------------------------------------------------- hand-offs

const decimal = (value: string | null) => (value ? value.replace(',', '.').trim() || null : null);

function nextProposalId(): string {
  const max = Math.max(...proposalsFixtures.all().map((p) => Number(p.id.slice(-4)) || 0));
  return `PRP-2026-${String(max + 1).padStart(4, '0')}`;
}

onFixtureEvents({
  // ProductProposed (SCR-211 Wyślij) → SCR-701 queue. Candidates come from the matching engine; in fixture mode a
  // seeded proposal with the same GTIN lends its candidates (the PF-03 demo GTIN 5907712000425).
  'proposal.submitted': (e) => {
    if (proposalsFixtures.find((p) => p.source?.sellerProposalId === e.sellerProposalId)) return;
    const path = e.category.split('›').map((part) => part.trim()).filter(Boolean);
    const category =
      catalogCategoryOptions.find((c) => c.path.join('/') === path.join('/')) ??
      catalogCategoryOptions.find((c) => c.path[0] === path[0]) ??
      catalogCategoryOptions[0]!;
    const sameGtin = proposalsFixtures.find((p) => p.gtin === e.gtin);
    const provisional = e.status === 'PROVISIONAL_CREATED';
    const proposal: ProductProposal = {
      id: nextProposalId(),
      name: e.name,
      gtin: e.gtin,
      sellerName: e.sellerName,
      sellerScore: 92,
      status: e.status,
      duplicateScore: e.similarity,
      salesCount: provisional ? 0 : null,
      activeOffers: provisional ? 1 : 0,
      ordersInProgress: 0,
      onSaleSince: provisional ? e.submittedAt : null,
      submittedAt: e.submittedAt,
      slaDueAt: new Date(Date.parse(e.submittedAt) + 48 * HOUR).toISOString(),
      brand: e.brand,
      categoryId: category.id,
      categoryPath: category.path,
      unit: e.unit,
      palletQty: e.perPallet,
      sdsAttached: e.sdsAttached,
      attributes: { volumeL: decimal(e.volumeL), ph: decimal(e.ph), weightKg: decimal(e.weightKg) },
      candidates: sameGtin?.candidates ?? [],
      photos: e.photos.map((photo) => ({ fileName: photo.name, sizeMb: (photo.size / 1_048_576).toFixed(1) })),
      source: { sellerProposalId: e.sellerProposalId, offerId: e.offerId },
    };
    proposalsFixtures.set([proposal, ...proposalsFixtures.all()]);
  },
});
