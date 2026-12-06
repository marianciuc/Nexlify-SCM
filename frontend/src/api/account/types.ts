/** Account-level data for the shell and the shared screens of "00 · Auth & Shell" (vault 82 §2.1). */

/** Company verification status (state machine `company` in status-meta, vault 81 §3). */
export type CompanyVerificationStatus =
  | 'NOT_VERIFIED'
  | 'PENDING'
  | 'VERIFIED'
  | 'REJECTED'
  | 'BLOCKED'
  | 'REVERIFICATION_DUE';

export interface CompanyStatus {
  companyId?: string;
  name: string;
  status: CompanyVerificationStatus;
  /** REVERIFICATION_DUE: deadline (ISO) — banner shown 14 / 7 / 1 day before (82 SCR-009). */
  reverificationDueAt?: string | null;
}

export type NotificationCategory = 'orders' | 'invoices' | 'rfq' | 'risk' | 'platform';
export type NotificationChannel = 'inApp' | 'email';

export interface NotificationChannelSetting {
  enabled: boolean;
  /** Transactional messages cannot be switched off (lock with explanation, 82 SCR-015). */
  locked?: boolean;
}

export interface NotificationPreferences {
  categories: Record<NotificationCategory, Record<NotificationChannel, NotificationChannelSetting>>;
  sound: boolean;
  dailyDigest: boolean;
}

export interface UserSession {
  id: string;
  device: string;
  detail: string;
  kind: 'desktop' | 'mobile';
  current: boolean;
}

/** SCR-005 step 1: registry lookup by NIP (`validate-tax-id`). */
export interface TaxIdLookup {
  nip: string;
  name: string;
  address: string;
  krs?: string;
  vatActive: boolean;
}

/** WAREHOUSE = warehouse only (no marketplace capability); BUY / BUY_SELL add the matching company capabilities. */
export type CompanyCapabilityChoice = 'WAREHOUSE' | 'BUY' | 'BUY_SELL';

export interface RegisterCompanyInput {
  nip: string;
  companyName: string;
  address: string;
  adminName: string;
  phone?: string;
  email: string;
  capabilities: CompanyCapabilityChoice;
  acceptTerms: boolean;
  acceptPrivacy: boolean;
}

export interface RegisterCompanyResult {
  companyId: string;
  email: string;
}

/** SCR-008: invitation token check (Keycloak required action UPDATE_PASSWORD). */
export interface InvitationInfo {
  token: string;
  name: string;
  email: string;
  invitedBy: string;
  companyName: string;
  expired: boolean;
}
