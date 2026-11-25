/** SCR-721 Firmy / SCR-722 Firma — szczegóły / DLG-714 Zablokuj firmę (vault 82, 37 §7). Money = decimal strings. */

export type CompanyCapability = 'BUY' | 'SELL';

/** KYB status of the company (machine `kyb` in status-meta); BLOCKED is derived from `block`. */
export type CompanyKybStatus = 'VERIFIED' | 'REVERIFICATION_DUE' | 'PENDING' | 'REJECTED' | 'NOT_VERIFIED';

export type CompanyBuyerTier = 'A' | 'B' | 'C' | 'D';
export type CompanyKybRisk = 'LOW' | 'MEDIUM' | 'HIGH';

export type CompanyBlockReason = 'REVERIFICATION_MISSED' | 'FRAUD_SUSPECTED' | 'PAYMENT_ARREARS' | 'TERMS_VIOLATION' | 'OTHER';

export interface CompanyBlock {
  reason: CompanyBlockReason;
  note: string;
  blockedAt: string;
  blockedBy: string;
}

export interface CompanyStaffMember {
  id: string;
  name: string;
  /** Company role label key: OWN / BUY / CFN / SAL / WOP … (roles.ts codes). */
  role: string;
  lastLoginAt: string | null;
}

export type CompanyKybEventKind = 'SUBMITTED' | 'VERIFIED' | 'REVERIFICATION_REQUIRED' | 'BLOCKED' | 'UNBLOCKED' | 'REJECTED';

export interface CompanyKybEvent {
  id: string;
  kind: CompanyKybEventKind;
  at: string;
  by?: string;
  capabilities?: CompanyCapability[];
  /** Due date of a re-verification request. */
  dueAt?: string;
  /** Still open (re-verification) → "Otwarta" chip; closed → "OK". */
  open?: boolean;
  note?: string;
}

export interface PlatformCompany {
  id: string;
  name: string;
  nip: string;
  krs?: string;
  regon?: string;
  city: string;
  capabilities: CompanyCapability[];
  kybStatus: CompanyKybStatus;
  kybRisk: CompanyKybRisk;
  /** Last KYB decision date. */
  kybCheckedAt: string | null;
  /** Next re-verification date (null = none planned). */
  reverifyAt: string | null;
  buyerTier: CompanyBuyerTier | null;
  buyerScore: number | null;
  /** Seller score S_s 0–100 (sellers only). */
  sellerScore: number | null;
  orders90d: number;
  ordersInReview: number;
  disputesTotal: number;
  disputesOpen: number;
  staff: CompanyStaffMember[];
  kybHistory: CompanyKybEvent[];
  /** KYB case to open from "Historia KYB" (SCR-712). */
  kybCaseId?: string;
  block?: CompanyBlock;
}

export interface CompaniesStats {
  total: number;
  sellers: number;
  /** Re-verification due within 30 days (or overdue). */
  reverificationDue30d: number;
  blocked: number;
  /** Not blocked, KYB verified or re-verification due. */
  active: number;
}

export interface BlockCompanyInput {
  companyId: string;
  reason: CompanyBlockReason;
  note: string;
  /** Operator name (fixture mode; the API takes it from the token). */
  by?: string;
}

export interface UnblockCompanyInput {
  companyId: string;
  note: string;
  by?: string;
}
