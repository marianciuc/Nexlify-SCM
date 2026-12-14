import { createFixtureCollection } from '@/api/fixture-store';
import { ApiError } from '@/api/http';

import type {
  CompanyStatus,
  CompanyVerificationStatus,
  InvitationInfo,
  NotificationPreferences,
  TaxIdLookup,
  UserSession,
} from './types';

/**
 * Dev-only switch for the SCR-009 banner states (S1–S3): `localStorage['nexlify_demo_company_status']`
 * = NOT_VERIFIED | PENDING | REVERIFICATION_DUE | BLOCKED. Default VERIFIED (no banner), as on the
 * workspace frames of the Figma file.
 */
export const DEMO_COMPANY_STATUS_KEY = 'nexlify_demo_company_status';

const STATUSES: CompanyVerificationStatus[] = ['NOT_VERIFIED', 'PENDING', 'VERIFIED', 'REJECTED', 'BLOCKED', 'REVERIFICATION_DUE'];

export function demoCompanyStatus(): CompanyVerificationStatus {
  try {
    const value = window.localStorage.getItem(DEMO_COMPANY_STATUS_KEY) as CompanyVerificationStatus | null;
    return value && STATUSES.includes(value) ? value : 'VERIFIED';
  } catch {
    return 'VERIFIED';
  }
}

/**
 * The company workspace (api/company fixtures, PF-04) owns the verification state once it is loaded:
 * SCR-803 "Wyślij do weryfikacji" and the KYB decision of the platform operator change the status, and the
 * shell banner follows through this resolver. `null` = no session state → the demo default above.
 */
export type CompanyStatusResolver = () => Pick<CompanyStatus, 'status' | 'reverificationDueAt'> | null;
let companyStatusResolver: CompanyStatusResolver | null = null;
export function registerCompanyStatusResolver(resolver: CompanyStatusResolver | null): void {
  companyStatusResolver = resolver;
}

export function companyStatusFixture(name: string | undefined, companyId: string | undefined): CompanyStatus {
  const resolved = companyStatusResolver?.() ?? null;
  const status = resolved?.status ?? demoCompanyStatus();
  return {
    companyId,
    name: name || 'Hurtownia Bracia Nowak sp. j.',
    status,
    // Figma SCR-009: "Ponowna weryfikacja KYB jest wymagana do 29.11.2026" (7 days ahead of the demo date).
    reverificationDueAt:
      status === 'REVERIFICATION_DUE' ? (resolved?.reverificationDueAt ?? new Date(Date.now() + 7 * 86_400_000).toISOString()) : null,
  };
}

export const INITIAL_PREFERENCES: NotificationPreferences = {
  categories: {
    orders: { inApp: { enabled: true }, email: { enabled: true } },
    invoices: { inApp: { enabled: true }, email: { enabled: true, locked: true } },
    rfq: { inApp: { enabled: true }, email: { enabled: false } },
    risk: { inApp: { enabled: true }, email: { enabled: true, locked: true } },
    platform: { inApp: { enabled: false }, email: { enabled: false } },
  },
  sound: true,
  dailyDigest: false,
};

export const preferencesFixtures = createFixtureCollection<NotificationPreferences>(() => [INITIAL_PREFERENCES]);

export const SESSIONS: UserSession[] = [
  { id: 'ses-1', device: 'Chrome · Windows', detail: 'to urządzenie · Warszawa', kind: 'desktop', current: true },
  { id: 'ses-2', device: 'Safari · iPhone', detail: 'wczoraj, 18:20', kind: 'mobile', current: false },
];

/** Registry data (KRS / CEIDG / VIES / Biała lista) — checksum-valid NIPs of the demo companies. */
export const TAX_ID_REGISTRY: TaxIdLookup[] = [
  {
    nip: '7792433421',
    name: 'Hurtownia Bracia Nowak sp. j.',
    address: 'ul. Szyszkowa 35, 02-285 Warszawa',
    krs: '0000412377',
    vatActive: true,
  },
  {
    nip: '5252248481',
    name: 'ChemPol S.A.',
    address: 'ul. Gdańska 14, 70-660 Szczecin',
    krs: '0000118842',
    vatActive: true,
  },
];

/** Already registered companies (TAX_ID_TAKEN) and e-mails (EMAIL_TAKEN). */
export const TAKEN_TAX_IDS = ['5252248481'];
export const TAKEN_EMAILS = ['a.kowalska@chempol.pl'];
/** E-mails starting with this prefix simulate the 429 rate limit (SCR-005 · Stan X2). */
export const RATE_LIMIT_EMAIL_PREFIX = 'limit@';

export function fixtureError(status: number, code: string, detail = code, field?: string): ApiError {
  return new ApiError({
    status,
    code,
    detail,
    errors: field ? [{ field, code, message: detail }] : [],
    correlationId: `7f3a-${Math.random().toString(16).slice(2, 6)}`,
  });
}

export const INVITATIONS: InvitationInfo[] = [
  {
    token: 'demo',
    name: 'Paweł Nowicki',
    email: 'p.nowicki@braci-nowak.pl',
    invitedBy: 'Anna Kowalska',
    companyName: 'Hurtownia Bracia Nowak',
    expired: false,
  },
  {
    token: 'expired',
    name: 'Paweł Nowicki',
    email: 'p.nowicki@braci-nowak.pl',
    invitedBy: 'Anna Kowalska',
    companyName: 'Hurtownia Bracia Nowak',
    expired: true,
  },
];
