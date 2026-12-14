/**
 * Figma demo data for page 08 Firma (SCR-801…812): Hurtownia Bracia Nowak sp. j. The verification record is
 * shared with the shell banner (api/account) and with the KYB queue of the platform operator (api/platform),
 * so PF-04 runs across the three workspaces within one browser session.
 */
import { demoCompanyStatus, registerCompanyStatusResolver } from '@/api/account/fixtures';
import type { CompanyVerificationStatus } from '@/api/account/types';
import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { vehiclesFixtures } from '@/api/logistics/ops-fixtures';
import { poolFixtures, tripFixtures } from '@/api/logistics/planning-fixtures';
import { kybCasesFixtures } from '@/api/platform/fixtures';
import type { KybCase, KybDocument } from '@/api/platform/types';

import type {
  ChangeSubscriptionInput,
  PlanCatalog,
  PlanUsage,
  Subscription,
  CompanyAddress,
  CompanyDocument,
  CompanyProfile,
  CompanyRegistryResult,
  CompanyCapability,
  CompanyVerification,
  Employee,
  ExportJob,
  FieldMapping,
  ImportJob,
  ImportRowIssue,
  IntegrationConnection,
  Webhook,
  WebhookDelivery,
} from './types';

export const DEMO_COMPANY_ID = 'cmp-nowak';

// --------------------------------------------------------------------------------------------- profile

export const profileFixtures = createFixtureCollection<CompanyProfile & { bankCheckUntil?: number | null }>(() => [
  {
    id: DEMO_COMPANY_ID,
    name: 'Hurtownia Bracia Nowak sp. j.',
    nip: '5261042837',
    regon: '146523987',
    krs: '0000412377',
    legalForm: 'spółka jawna',
    address: 'ul. Szyszkowa 35, 02-285 Warszawa',
    invoiceEmail: 'faktury@braci-nowak.pl',
    paymentTermDays: 14,
    ksef: true,
    capabilities: ['BUY'],
    bank: { iban: 'PL61109010140000071219812874', bankName: 'Santander Bank Polska', whitelist: 'MATCH' },
    bankCheckUntil: null,
  },
]);

/** The white-list check of a new IBAN "takes a few minutes" (DLG-801) — a few seconds in the demo. */
export const BANK_CHECK_MS = 12_000;

export function readProfile(): CompanyProfile {
  const stored = profileFixtures.all()[0]!;
  if (stored.bank.whitelist === 'CHECKING' && stored.bankCheckUntil && Date.now() >= stored.bankCheckUntil) {
    profileFixtures.update(
      () => true,
      (p) => ({ ...p, bank: { ...p.bank, whitelist: 'MATCH' }, bankCheckUntil: null })
    );
  }
  const profile = { ...profileFixtures.all()[0]! };
  delete profile.bankCheckUntil;
  return profile;
}

// ---------------------------------------------------------------------------------------- verification

const CHECKED_AT = '2026-11-15T09:31:00+01:00';

const REGISTRIES: CompanyRegistryResult[] = [
  { registry: 'KRS', state: 'OK', status: 'aktywna', fieldKey: 'number', value: '0000412377', mono: true, checkedAt: CHECKED_AT },
  { registry: 'VIES', state: 'OK', status: 'aktywny', fieldKey: 'vatEu', value: 'PL5261042837', mono: true, checkedAt: CHECKED_AT },
  { registry: 'VAT_WHITELIST', state: 'OK', status: 'czynny', fieldKey: 'account', value: 'zgodny', checkedAt: CHECKED_AT },
  { registry: 'REGON', state: 'OK', status: 'aktywny', fieldKey: 'pkd', value: '46.75.Z', mono: true, checkedAt: CHECKED_AT },
];

const DOCS_BASE: CompanyDocument[] = [
  { type: 'KRS_EXTRACT', status: 'ACCEPTED', fileName: 'odpis_KRS_0000412377.pdf', sizeBytes: 1_258_291, addedAt: '2026-11-15T09:20:00+01:00' },
  { type: 'POWER_OF_ATTORNEY', status: 'UPLOADED', fileName: 'pelnomocnictwo_AK.pdf', sizeBytes: 419_430, addedAt: '2026-11-15T09:24:00+01:00' },
  { type: 'BANK_CONFIRMATION', status: 'OPTIONAL' },
];

/** PF-04 start: the extract is uploaded, the power of attorney is still missing. */
const DOCS_START: CompanyDocument[] = [
  { ...DOCS_BASE[0]!, status: 'UPLOADED' },
  { type: 'POWER_OF_ATTORNEY', status: 'MISSING' },
  { type: 'BANK_CONFIRMATION', status: 'OPTIONAL' },
];

interface VerificationRecord {
  id: 'verification';
  /** `null` → follow the demo default of the shell (account fixtures). */
  status: CompanyVerificationStatus | null;
  /** Submitted in this session → the status follows this platform KYB case. */
  linkedCaseId: string | null;
  submittedAt: string | null;
  validUntil: string | null;
  reverificationDueAt: string | null;
  rejectionReason: string | null;
  documents: CompanyDocument[];
}

const seedVerification = (): VerificationRecord => ({
  id: 'verification',
  status: null,
  linkedCaseId: null,
  submittedAt: '2026-11-15T09:40:00+01:00',
  validUntil: '2027-10-14',
  reverificationDueAt: '2026-11-29',
  rejectionReason: 'Reprezentant nie figuruje w KRS — prześlij pełnomocnictwo.',
  documents: DOCS_BASE,
});

export const verificationFixtures = createFixtureCollection<VerificationRecord>(() => [seedVerification()]);

/** `?scenario=` values that put the company into one of the six SCR-803 states for the session. */
const STATUS_SCENARIOS: Record<string, CompanyVerificationStatus> = {
  notVerified: 'NOT_VERIFIED',
  pending: 'PENDING',
  verified: 'VERIFIED',
  rejected: 'REJECTED',
  reverification: 'REVERIFICATION_DUE',
  blocked: 'BLOCKED',
};

let appliedScenario: string | null = null;

/** Applies a status scenario once per URL change, so the flow can move on from it (submit → PENDING). */
function syncStatusScenario(): void {
  const scenario = fixtureScenario();
  if (scenario === appliedScenario) return;
  appliedScenario = scenario;
  const status = scenario ? STATUS_SCENARIOS[scenario] : undefined;
  if (!status) return;
  const seed = seedVerification();
  verificationFixtures.set([
    {
      ...seed,
      status,
      submittedAt: status === 'NOT_VERIFIED' ? null : status === 'PENDING' ? '2026-11-20T09:40:00+01:00' : seed.submittedAt,
      documents:
        status === 'NOT_VERIFIED'
          ? DOCS_START
          : status === 'REJECTED'
            ? DOCS_BASE.map((d) =>
                d.type === 'POWER_OF_ATTORNEY' ? { ...d, status: 'REJECTED', note: 'Brak podpisu kwalifikowanego — prześlij ponownie' } : d
              )
            : status === 'VERIFIED'
              ? DOCS_BASE.map((d) => (d.status === 'UPLOADED' ? { ...d, status: 'ACCEPTED' } : d))
              : DOCS_BASE,
    },
  ]);
}

function linkedCase(record: VerificationRecord): KybCase | undefined {
  return record.linkedCaseId ? kybCasesFixtures.find((c) => c.id === record.linkedCaseId) : undefined;
}

const CASE_STATUS: Record<KybCase['status'], CompanyVerificationStatus> = {
  PENDING: 'PENDING',
  NEEDS_INFO: 'PENDING',
  VERIFIED: 'VERIFIED',
  REJECTED: 'REJECTED',
  REVERIFICATION_DUE: 'REVERIFICATION_DUE',
  BLOCKED: 'BLOCKED',
};

/** Company view of the verification: session record + decision of the platform operator on the linked case. */
export function readVerification(): CompanyVerification {
  syncStatusScenario();
  const record = verificationFixtures.all()[0]!;
  const kybCase = linkedCase(record);
  const status = kybCase ? CASE_STATUS[kybCase.status] : (record.status ?? demoCompanyStatus());
  const decided = kybCase?.status === 'VERIFIED';
  const documents = record.documents.map((doc): CompanyDocument => {
    if (!kybCase) {
      return status === 'VERIFIED' && doc.status === 'UPLOADED' ? { ...doc, status: 'ACCEPTED' } : doc;
    }
    const remote = kybCase.documents.find((d) => d.type === doc.type);
    if (remote?.status === 'rejected') return { ...doc, status: 'REJECTED', note: remote.note ?? null };
    if (kybCase.status === 'NEEDS_INFO' && kybCase.infoRequest?.documents.includes(doc.type) && doc.status !== 'UPLOADED') {
      return { type: doc.type, status: 'MISSING' };
    }
    if (decided && doc.fileName) return { ...doc, status: 'ACCEPTED' };
    return doc;
  });
  return {
    status,
    submittedAt: status === 'NOT_VERIFIED' ? null : (kybCase?.submittedAt ?? record.submittedAt),
    validUntil: status === 'VERIFIED' ? (kybCase?.decision?.reverifyAt ?? record.validUntil) : null,
    reverificationDueAt: status === 'REVERIFICATION_DUE' ? record.reverificationDueAt : null,
    rejectionReason: status === 'REJECTED' ? (kybCase?.rejection?.message ?? record.rejectionReason) : null,
    infoRequest: kybCase?.status === 'NEEDS_INFO' && kybCase.infoRequest ? { message: kybCase.infoRequest.message, dueAt: kybCase.infoRequest.dueAt } : null,
    registries: REGISTRIES,
    documents,
  };
}

/** Marks a document of the session record as uploaded (DLG-802). */
export function storeDocument(doc: CompanyDocument): void {
  // Materialise what the company currently sees (incl. operator rejections) before replacing one row.
  const current = readVerification().documents;
  verificationFixtures.update(
    () => true,
    (record) => ({ ...record, documents: current.map((d) => (d.type === doc.type ? doc : d)) })
  );
}

const KYB_DOC_ID: Record<CompanyDocument['type'], string> = {
  KRS_EXTRACT: 'doc-krs',
  POWER_OF_ATTORNEY: 'doc-poa',
  BANK_CONFIRMATION: 'doc-bank',
};

function toKybDocuments(documents: CompanyDocument[], previous: KybDocument[] = []): KybDocument[] {
  const mine = documents.map((doc): KybDocument => {
    const uploaded = doc.status === 'UPLOADED' || doc.status === 'ACCEPTED';
    return {
      id: KYB_DOC_ID[doc.type],
      type: doc.type,
      status: uploaded ? 'done' : 'missing',
      fileName: uploaded ? (doc.fileName ?? undefined) : undefined,
      note: uploaded ? undefined : doc.type === 'BANK_CONFIRMATION' ? 'Wymagane do płatności odroczonych' : undefined,
    };
  });
  const others = previous.filter((d) => !mine.some((m) => m.type === d.type));
  // Keep the queue order of the platform screens: KRS, NIP/REGON, power of attorney, bank.
  const order: KybDocument['type'][] = ['KRS_EXTRACT', 'NIP_REGON', 'POWER_OF_ATTORNEY', 'BANK_CONFIRMATION'];
  return [...mine, ...others].sort((a, b) => order.indexOf(a.type) - order.indexOf(b.type));
}

const SLA_MS = 24 * 3600 * 1000;

/**
 * DLG-803 "Wyślij": the company becomes PENDING and its KYB case is created / refreshed in the platform
 * store, so the verification officer sees it at the top of SCR-711 with a fresh 24 h SLA.
 */
export function submitVerification(capabilities?: CompanyCapability[]): CompanyVerification {
  const before = readVerification();
  const profile = readProfile();
  const now = new Date();
  const submittedAt = now.toISOString();
  const slaDueAt = new Date(now.getTime() + SLA_MS).toISOString();
  const existing = kybCasesFixtures.find((c) => c.companyId === DEMO_COMPANY_ID);
  const type: KybCase['type'] = before.status === 'REVERIFICATION_DUE' || before.status === 'VERIFIED' ? 'REVERIFICATION' : 'INITIAL';
  const base = {
    status: 'PENDING' as const,
    type,
    submittedAt,
    slaDueAt,
    companyName: profile.name,
    nip: profile.nip,
    requestedCapabilities: capabilities ?? profile.capabilities,
    iban: profile.bank.iban,
    ibanWhitelisted: profile.bank.whitelist === 'MATCH',
    decision: null,
    rejection: null,
    infoRequest: null,
  };
  let caseId: string;
  if (existing) {
    caseId = existing.id;
    kybCasesFixtures.update(
      (c) => c.id === existing.id,
      (c) => ({ ...c, ...base, documents: toKybDocuments(before.documents, c.documents) })
    );
  } else {
    caseId = `KYB-2026-${String(143 + kybCasesFixtures.all().length).padStart(4, '0')}`;
    kybCasesFixtures.upsert(
      {
        id: caseId,
        companyId: DEMO_COMPANY_ID,
        shortName: 'Hurtownia Bracia Nowak',
        representatives: ['J. Nowak', 'P. Nowak'],
        registries: [],
        riskFactors: [{ code: 'ACTIVE_VAT', label: 'Aktywny VAT, VIES OK', points: 0 }],
        ...base,
        documents: toKybDocuments(before.documents),
      },
      (c) => c.id
    );
  }
  verificationFixtures.update(
    () => true,
    (record) => ({
      ...record,
      status: 'PENDING',
      linkedCaseId: caseId,
      submittedAt,
      documents: before.documents.map((d) => (d.status === 'REJECTED' ? { type: d.type, status: 'MISSING' } : d)),
    })
  );
  return readVerification();
}

// The shell banner (SCR-009) reads the same record once this module is loaded.
registerCompanyStatusResolver(() => {
  syncStatusScenario();
  const record = verificationFixtures.all()[0]!;
  if (record.status === null && !record.linkedCaseId) return null;
  const view = readVerification();
  return { status: view.status, reverificationDueAt: view.reverificationDueAt };
});

// ------------------------------------------------------------------------------------------- employees

export const employeesFixtures = createFixtureCollection<Employee>(() => [
  { id: 'emp-ak', name: 'Anna Kowalska', email: 'a.kowalska@braci-nowak.pl', roles: ['COMPANY_ADMIN', 'BUYER'], status: 'ACTIVE', form: 'f', activeSessions: 2, openCarts: 1 },
  { id: 'emp-jn', name: 'Jan Nowak', email: 'j.nowak@braci-nowak.pl', roles: ['OWNER', 'FINANCE'], status: 'ACTIVE', form: 'm', activeSessions: 1, openCarts: 0 },
  { id: 'emp-pn', name: 'Paweł Nowicki', email: 'p.nowicki@braci-nowak.pl', roles: ['BUYER'], status: 'INVITED', form: 'm', inviteExpiresInHours: 72, activeSessions: 0, openCarts: 0 },
  { id: 'emp-oz', name: 'Ola Zielińska', email: 'o.zielinska@braci-nowak.pl', roles: ['FINANCE'], status: 'DEACTIVATED', form: 'f', activeSessions: 0, openCarts: 0 },
]);

export const COMPANY_WAREHOUSES = [
  { id: 'MAG-WAW-01', name: 'Magazyn główny · Warszawa' },
  { id: 'MAG-LDZ-01', name: 'Oddział Łódź' },
];

// ------------------------------------------------------------------------------------------- locations

export const addressesFixtures = createFixtureCollection<CompanyAddress>(() => [
  {
    id: 'adr-waw',
    name: 'Magazyn główny',
    street: 'ul. Szyszkowa 35',
    postalCode: '02-285',
    city: 'Warszawa',
    contact: 'Anna Kowalska · +48 600 100 200',
    window: 'weekdays-7-15',
    kind: 'DEFAULT',
    liftRequired: false,
    geo: { lat: 52.1672, lng: 20.9361 },
  },
  {
    id: 'adr-ldz',
    name: 'Oddział Łódź',
    street: 'ul. Piotrkowska 120',
    postalCode: '90-006',
    city: 'Łódź',
    contact: 'Marek Lis · +48 600 300 410',
    window: 'weekdays-8-16',
    kind: 'DELIVERY',
    liftRequired: false,
    geo: { lat: 51.7626, lng: 19.4577 },
  },
  {
    id: 'adr-rad',
    name: 'Sklep Radom',
    street: 'ul. Żeromskiego 44',
    postalCode: '26-600',
    city: 'Radom',
    contact: 'Ewa Sowa · +48 600 410 220',
    window: 'tue-thu-10-14',
    kind: 'DELIVERY',
    liftRequired: false,
    geo: null,
  },
]);

/** Receiving window presets of DLG-807 (`company.locations.windows.<id>`). */
export const ADDRESS_WINDOWS = ['weekdays-7-15', 'weekdays-8-16', 'tue-thu-10-14', 'weekdays-6-22'] as const;

/** Fixture geocoder: city centre + a small offset by street (the real service geocodes on save). */
const CITY_GEO: Record<string, { lat: number; lng: number }> = {
  warszawa: { lat: 52.2297, lng: 21.0122 },
  łódź: { lat: 51.7592, lng: 19.456 },
  radom: { lat: 51.4027, lng: 21.1471 },
  kraków: { lat: 50.0647, lng: 19.945 },
  poznań: { lat: 52.4064, lng: 16.9252 },
  szczecin: { lat: 53.4285, lng: 14.5528 },
};

export function geocodeFixture(city: string, street: string): { lat: number; lng: number } | null {
  const base = CITY_GEO[city.trim().toLowerCase()];
  if (!base) return null;
  const seed = [...street].reduce((sum, ch) => sum + ch.charCodeAt(0), 0);
  return { lat: base.lat + ((seed % 40) - 20) / 2000, lng: base.lng + ((seed % 60) - 30) / 2000 };
}

// ---------------------------------------------------------------------------------------- integrations

export const connectionsFixtures = createFixtureCollection<IntegrationConnection>(() => [
  {
    id: 'con-optima',
    name: 'ERP Comarch Optima',
    type: 'CSV_API',
    scopes: ['OFFERS', 'RECEIPTS', 'ORDERS'],
    keyMask: 'nx_live_…7f3a',
    lastUsedAt: '2026-11-22T08:14:00+01:00',
    status: 'ACTIVE',
    createdAt: '2026-11-02T10:05:00+01:00',
    createdBy: 'Anna Kowalska',
    rateLimitPerMinute: 600,
    rotatedAt: null,
  },
  {
    id: 'con-wms',
    name: 'WMS Magazyn Warszawa',
    type: 'JSON_API',
    scopes: ['RECEIPTS'],
    keyMask: 'nx_live_…c21d',
    lastUsedAt: '2026-11-21T17:40:00+01:00',
    status: 'ACTIVE',
    createdAt: '2026-10-12T09:00:00+02:00',
    createdBy: 'Anna Kowalska',
    rateLimitPerMinute: 600,
    rotatedAt: null,
  },
  {
    id: 'con-cennik',
    name: 'Arkusz cennika (test)',
    type: 'CSV',
    scopes: ['OFFERS'],
    keyMask: 'nx_test_…09be',
    lastUsedAt: '2026-11-02T12:03:00+01:00',
    status: 'REVOKED',
    createdAt: '2026-10-28T12:00:00+01:00',
    createdBy: 'Jan Nowak',
    rateLimitPerMinute: 60,
    rotatedAt: null,
  },
]);

const ISSUE_HEAD: ImportRowIssue[] = [
  {
    row: 17,
    sku: 'ON-4502',
    code: 'GTIN_NOT_FOUND',
    column: 'ean',
    message: 'GTIN 5901234999990 nie istnieje w katalogu',
    hint: 'Zgłoś produkt lub popraw GTIN',
    detail: 'GTIN 5901234999990 nie istnieje w katalogu produktów Nexlify.',
    fix: 'Zgłoś nowy produkt do katalogu albo popraw GTIN i zaimportuj ponownie. Pozostałe wiersze zostały już zapisane.',
    values: [
      { column: 'sku', value: 'ON-4502' },
      { column: 'nazwa', value: 'Folia stretch 23 µm 500 mm' },
      { column: 'ean', value: '5901234999990' },
      { column: 'cena_netto', value: '17,20' },
    ],
  },
  {
    row: 44,
    sku: 'ON-4519',
    code: 'PRICE_FORMAT',
    column: 'cena_netto',
    message: '„17.2O” — litera O zamiast zera',
    hint: 'Użyj formatu 17,20',
    detail: 'Wartość „17.2O” nie jest liczbą — zawiera literę O zamiast zera.',
    fix: 'Popraw w pliku na 17,20 i zaimportuj ponownie. Pozostałe wiersze zostały już zapisane.',
    values: [
      { column: 'sku', value: 'ON-4519' },
      { column: 'nazwa', value: 'Taśma pakowa 48 mm × 66 m' },
      { column: 'cena_netto', value: '17.2O' },
      { column: 'moq', value: '36' },
    ],
  },
  {
    row: 102,
    sku: 'ON-4611',
    code: 'MOQ_STEP',
    column: 'moq',
    message: 'MOQ 45 nie jest wielokrotnością kroku 40',
    hint: 'Ustaw 40 lub 80',
    detail: 'Minimalna ilość 45 nie jest wielokrotnością kroku zamówienia 40.',
    fix: 'Ustaw w pliku 40 lub 80 i zaimportuj ponownie. Pozostałe wiersze zostały już zapisane.',
    values: [
      { column: 'sku', value: 'ON-4611' },
      { column: 'nazwa', value: 'Karton klapowy 400×300×200' },
      { column: 'cena_netto', value: '2,35' },
      { column: 'moq', value: '45' },
    ],
  },
  {
    row: 388,
    sku: 'ON-4980',
    code: 'DUPLICATE_SKU',
    column: 'sku',
    message: 'SKU powtórzone w wierszu 12',
    hint: 'Usuń duplikat',
    detail: 'SKU ON-4980 występuje już w wierszu 12 tego pliku.',
    fix: 'Usuń powtórzony wiersz i zaimportuj ponownie. Pozostałe wiersze zostały już zapisane.',
    values: [
      { column: 'sku', value: 'ON-4980' },
      { column: 'nazwa', value: 'Wypełniacz papierowy 80 g' },
      { column: 'cena_netto', value: '54,00' },
      { column: 'moq', value: '10' },
    ],
  },
];

/** 14 issues of import #2211: the four rows drawn in Figma + ten more of the same kinds. */
export function demoIssues(count = 14): ImportRowIssue[] {
  const extra = Array.from({ length: Math.max(0, count - ISSUE_HEAD.length) }, (_, i): ImportRowIssue => {
    const template = ISSUE_HEAD[i % ISSUE_HEAD.length]!;
    const row = 420 + i * 67;
    const sku = `ON-${5010 + i * 13}`;
    return {
      ...template,
      row,
      sku,
      message: template.code === 'DUPLICATE_SKU' ? `SKU powtórzone w wierszu ${row - 31}` : template.message,
      detail: template.code === 'DUPLICATE_SKU' ? `SKU ${sku} występuje już w wierszu ${row - 31} tego pliku.` : template.detail,
      values: template.values.map((v) => (v.column === 'sku' ? { ...v, value: sku } : v)),
    };
  });
  return [...ISSUE_HEAD, ...extra].slice(0, count);
}

export type StoredImportJob = ImportJob & {
  /** Final state the simulated processing ends in. */
  outcome?: Pick<ImportJob, 'status' | 'created' | 'updated' | 'skipped' | 'errorCount' | 'issues' | 'failureMessage' | 'correlationId'>;
  startedAtMs?: number;
};

export const importJobsFixtures = createFixtureCollection<StoredImportJob>(() => [
  {
    id: '2211',
    connectionId: 'con-optima',
    connectionName: 'ERP Comarch Optima',
    fileName: 'oferty_listopad.csv',
    kind: 'OFFERS',
    createdAt: '2026-11-22T08:14:00+01:00',
    status: 'COMPLETED_WITH_ERRORS',
    totalRows: 1248,
    created: 3,
    updated: 1231,
    skipped: 0,
    errorCount: 14,
    progress: 100,
    dryRun: false,
    idempotencyKey: 'imp-2026-11-22-oferty-01',
    issues: demoIssues(),
  },
  {
    id: '2210',
    connectionId: 'con-wms',
    connectionName: 'WMS',
    fileName: 'przyjecia_2111.json',
    kind: 'RECEIPTS',
    createdAt: '2026-11-21T17:40:00+01:00',
    status: 'COMPLETED',
    totalRows: 36,
    created: 36,
    updated: 0,
    skipped: 0,
    errorCount: 0,
    progress: 100,
    dryRun: false,
    idempotencyKey: 'imp-2026-11-21-przyjecia-01',
    issues: [],
  },
  {
    id: '2203',
    connectionId: 'con-optima',
    connectionName: 'ERP Comarch Optima',
    fileName: 'przyjecia_W44.csv',
    kind: 'RECEIPTS',
    createdAt: '2026-10-31T16:20:00+01:00',
    status: 'COMPLETED',
    totalRows: 58,
    created: 58,
    updated: 0,
    skipped: 0,
    errorCount: 0,
    progress: 100,
    dryRun: false,
    idempotencyKey: 'imp-2026-10-31-przyjecia-01',
    issues: [],
  },
  {
    id: '2198',
    connectionId: 'con-optima',
    connectionName: 'ERP Comarch Optima',
    fileName: 'oferty_pazdziernik.csv',
    kind: 'OFFERS',
    createdAt: '2026-10-24T08:02:00+02:00',
    status: 'COMPLETED',
    totalRows: 1196,
    created: 12,
    updated: 1184,
    skipped: 0,
    errorCount: 0,
    progress: 100,
    dryRun: false,
    idempotencyKey: 'imp-2026-10-24-oferty-01',
    issues: [],
  },
]);

/** Simulated processing: 2.5 s validation, 2.5 s apply, then the stored outcome. */
const VALIDATE_MS = 2500;
const APPLY_MS = 2500;

export function advanceImportJob(job: StoredImportJob): StoredImportJob {
  if (!job.outcome || !job.startedAtMs) return job;
  const elapsed = Date.now() - job.startedAtMs;
  if (elapsed < VALIDATE_MS) return { ...job, status: 'VALIDATING', progress: Math.round((elapsed / VALIDATE_MS) * 62) };
  // A file that fails validation never reaches APPLYING.
  if (job.outcome.status !== 'REJECTED' && elapsed < VALIDATE_MS + APPLY_MS) {
    return { ...job, status: 'APPLYING', progress: 62 + Math.round(((elapsed - VALIDATE_MS) / APPLY_MS) * 38) };
  }
  const done: StoredImportJob = { ...job, ...job.outcome, progress: 100, outcome: undefined, startedAtMs: undefined };
  importJobsFixtures.update(
    (j) => j.id === job.id,
    () => done
  );
  return done;
}

export const mappingFixtures = createFixtureCollection<FieldMapping>(() => [
  {
    connectionId: 'con-optima',
    fileName: 'oferty_listopad.csv',
    separator: ';',
    encoding: 'UTF-8',
    rows: 1248,
    columns: [
      { column: 'sku', field: 'externalSku', rule: 'single', example: 'ON-4471' },
      { column: 'nazwa', field: 'offerName', rule: null, example: 'Folia stretch 23 µm 500 mm' },
      { column: 'ean', field: 'gtin', rule: 'catalogCheck', example: '5901234123457' },
      { column: 'cena_netto', field: 'netPrice', rule: 'decimalComma', example: '17,20' },
      { column: 'moq', field: 'moq', rule: 'integer', example: '40' },
      { column: 'magazyn', field: 'warehouse', rule: 'warehouseCode', example: 'WAW1' },
    ],
    match: { matched: 1231, newOffers: 3, missingGtin: 14, coveragePct: 98.6 },
    savedAt: '2026-11-02T10:30:00+01:00',
  },
]);

export const WEBHOOK_EVENTS = ['order.status_changed', 'invoice.issued', 'shipment.delivered', 'rfq.awarded'] as const;

export const webhooksFixtures = createFixtureCollection<Webhook>(() => [
  {
    id: 'wh-erp',
    name: 'ERP Comarch Optima',
    url: 'https://erp.braci-nowak.pl/hooks/nexlify',
    events: ['order.status_changed', 'invoice.issued'],
    status: 'ACTIVE',
    lastDeliveryAt: '2026-11-22T08:15:02+01:00',
    lastCode: 200,
    secretMask: 'whsec_••••••••••••••••••••3f9a',
  },
  {
    id: 'wh-wms',
    name: 'WMS Magazyn Warszawa',
    url: 'https://wms.braci-nowak.pl/in',
    events: ['shipment.delivered'],
    status: 'ACTIVE',
    lastDeliveryAt: '2026-11-20T13:43:11+01:00',
    lastCode: 200,
    secretMask: 'whsec_••••••••••••••••••••81c2',
  },
  {
    id: 'wh-zapier',
    name: 'Zapier',
    url: 'https://hooks.zapier.com/…/8812',
    events: ['rfq.awarded'],
    status: 'RETRYING',
    lastDeliveryAt: '2026-11-17T10:32:10+01:00',
    lastCode: 503,
    secretMask: 'whsec_••••••••••••••••••••a07e',
  },
]);

export const deliveriesFixtures = createFixtureCollection<WebhookDelivery>(() => [
  {
    id: 'dlv-1',
    webhookId: 'wh-erp',
    at: '2026-11-22T08:15:02+01:00',
    event: 'order.status_changed',
    url: 'https://erp.braci-nowak.pl/hooks/nexlify',
    code: 200,
    attempt: 1,
    maxAttempts: 8,
    durationMs: 142,
    status: 'DELIVERED',
    nextAttemptAt: null,
  },
  {
    id: 'dlv-2',
    webhookId: 'wh-zapier',
    at: '2026-11-17T10:32:10+01:00',
    event: 'rfq.awarded',
    url: 'https://hooks.zapier.com/…/8812',
    code: 503,
    attempt: 3,
    maxAttempts: 8,
    durationMs: null,
    status: 'RETRYING',
    nextAttemptAt: '2026-11-17T11:32:00+01:00',
  },
  {
    id: 'dlv-3',
    webhookId: 'wh-zapier',
    at: '2026-11-17T10:02:10+01:00',
    event: 'rfq.awarded',
    url: 'https://hooks.zapier.com/…/8812',
    code: 503,
    attempt: 1,
    maxAttempts: 8,
    durationMs: null,
    status: 'FAILED',
    nextAttemptAt: null,
  },
  {
    id: 'dlv-4',
    webhookId: 'wh-wms',
    at: '2026-11-20T13:43:11+01:00',
    event: 'shipment.delivered',
    url: 'https://wms.braci-nowak.pl/in',
    code: 200,
    attempt: 1,
    maxAttempts: 8,
    durationMs: 98,
    status: 'DELIVERED',
    nextAttemptAt: null,
  },
]);

export const exportsFixtures = createFixtureCollection<ExportJob>(() => [
  { id: 'exp-3', fileName: 'faktury_2026-10.xlsx', kind: 'INVOICES', period: '10.2026', createdAt: '2026-11-01T06:00:00+01:00', sizeKb: 84, status: 'READY' },
  { id: 'exp-2', fileName: 'zamowienia_2026-10.csv', kind: 'ORDERS', period: '10.2026', createdAt: '2026-11-01T06:00:00+01:00', sizeKb: 212, status: 'READY' },
  { id: 'exp-1', fileName: 'stany_2026-11-21.csv', kind: 'STOCK', period: '21.11.2026', createdAt: '2026-11-21T18:00:00+01:00', sizeKb: 38, status: 'READY' },
]);

// ---------------------------------------------------------------------------------- plan and modules (WS-0)

/** Mirrors `nexlify.plans` of svc-users (the UI never hard-codes these — it reads them from the API). */
export const PLAN_CATALOG_FIXTURE: PlanCatalog = {
  plans: [
    { code: 'START', pricePln: 0, maxWarehouses: 1, maxUsers: 1, maxDocumentsPerMonth: 50, features: [] },
    { code: 'MAGAZYN', pricePln: 49, maxWarehouses: 3, maxUsers: 3, maxDocumentsPerMonth: null, features: [] },
    {
      code: 'MAGAZYN_PRO',
      pricePln: 129,
      maxWarehouses: null,
      maxUsers: 10,
      maxDocumentsPerMonth: null,
      features: ['FORECAST', 'BIN_LOCATIONS', 'API'],
    },
  ],
  modules: [
    { code: 'MARKET', available: true, pricing: 'COMMISSION' },
    { code: 'TRANSPORT', available: true, pricing: 'PER_VEHICLE', pricePlnPerVehicle: 39 },
    { code: 'COURIERS', available: false, pricing: 'PER_LABEL' },
    { code: 'DEFERRED_PAYMENT', available: false, pricing: 'PARTNER_FEE' },
  ],
};

/** Demo company: MAGAZYN_PRO + MARKET. */
export const subscriptionFixtures = createFixtureCollection<Subscription>(() => [
  {
    plan: 'MAGAZYN_PRO',
    modules: ['MARKET'],
    features: ['FORECAST', 'BIN_LOCATIONS', 'API'],
    maxWarehouses: null,
    maxUsers: 10,
    maxDocumentsPerMonth: null,
    usedUsers: 4,
    changedAt: '2026-11-02T09:00:00+01:00',
  },
]);

/** What the logistic service tells `users` about the fleet: vehicles that are not retired, trips and shipments in progress. */
export function readTransportUsage() {
  return {
    activeVehicles: vehiclesFixtures.all().filter((v) => v.status !== 'RETIRED').length,
    openTrips: tripFixtures.all().filter((t) => t.status === 'APPROVED' || t.status === 'IN_PROGRESS').length,
    openShipments: poolFixtures.all().filter((s) => s.status === 'PLANNED').length,
  };
}

const TRANSPORT_PRICE_FIXTURE = 39;

export function readSubscription(): Subscription {
  const sub = subscriptionFixtures.all()[0]!;
  if (!sub.modules.includes('TRANSPORT')) return { ...sub, transport: null };
  const { activeVehicles } = readTransportUsage();
  return { ...sub, transport: { activeVehicles, monthlyPln: activeVehicles * TRANSPORT_PRICE_FIXTURE } };
}

export function readPlanUsage(): PlanUsage {
  const sub = readSubscription();
  return {
    warehouses: 2,
    maxWarehouses: sub.maxWarehouses,
    documentsThisMonth: 37,
    maxDocumentsPerMonth: sub.maxDocumentsPerMonth,
    period: new Date().toISOString().slice(0, 7),
    marketEnabled: sub.modules.includes('MARKET'),
  };
}

export function applySubscription(input: ChangeSubscriptionInput): Subscription {
  const plan = PLAN_CATALOG_FIXTURE.plans.find((p) => p.code === input.plan)!;
  const modules = input.modules.filter((m) => PLAN_CATALOG_FIXTURE.modules.find((x) => x.code === m)?.available);
  // switching TRANSPORT off with trips in progress or planned shipments is refused (WS-6 §5.8)
  if (readSubscription().modules.includes('TRANSPORT') && !modules.includes('TRANSPORT')) {
    const { openTrips, openShipments } = readTransportUsage();
    if (openTrips + openShipments > 0) {
      throw new ApiError({
        status: 409,
        code: 'PLAN_DOWNGRADE_BLOCKED',
        detail: `TRANSPORT cannot be switched off: ${openTrips} open trips and ${openShipments} planned shipments`,
        extra: { module: 'TRANSPORT', openTrips, openShipments },
      });
    }
  }
  return subscriptionFixtures.update(
    () => true,
    (s) => ({
      ...s,
      plan: plan.code,
      modules,
      features: plan.features,
      maxWarehouses: plan.maxWarehouses,
      maxUsers: plan.maxUsers,
      maxDocumentsPerMonth: plan.maxDocumentsPerMonth,
      changedAt: new Date().toISOString(),
    })
  )!;
}
