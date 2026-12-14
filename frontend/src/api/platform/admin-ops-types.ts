import type { RoleCode } from '@/lib/access';

/** Platform-operator roles (vault 03 §5.1, 9 codes) — the ones SCR-731 / DLG-731 / DLG-732 assign. */
export type PlatformRoleCode = Extract<RoleCode, 'ADM' | 'VER' | 'CAT' | 'PLN' | 'DSP' | 'HUB' | 'DRV' | 'FIN' | 'MOD'>;

// ------------------------------------------------------------------------------------------- SCR-725

/** One immutable audit-log row (vault 82 SCR-725: who, what, when, correlationId). */
export interface AuditEntry {
  id: string;
  /** ISO timestamp. */
  at: string;
  /** Display name, or `system` for automated actions. */
  actor: string;
  /** Platform role the action was performed under; `null` for the system. */
  role: PlatformRoleCode | null;
  /** Machine action code, e.g. `risk.review.approve` (the domain is the first segment). */
  action: string;
  /** Business object: document number or company / category name. */
  object: string;
  correlationId: string;
}

export type AuditEntryInput = Omit<AuditEntry, 'id' | 'at' | 'correlationId'> & Partial<Pick<AuditEntry, 'at' | 'correlationId'>>;

// ------------------------------------------------------------------------------------------- SCR-726

export interface PlatformAnalyticsPeriod {
  /** `YYYY-MM`. */
  id: string;
}

/** KPI values for one month; `null` = not enough real events ("Za mało danych", 82 S). */
export interface PlatformKpis {
  period: string;
  /** Buyer savings C_solo − cost (PLN decimal string). */
  buyerSavings: string | null;
  /** Savings vs solo runs, percent (negative = cheaper). */
  savingsVsSoloPct: number | null;
  /** Vehicle fill (0–1) by mass · LDM. */
  fillRate: number | null;
  fillDeltaPp: number | null;
  /** OTIF (0–1). */
  otif: number | null;
  otifDeltaPp: number | null;
  deliveries: number;
  co2AvoidedTonnes: number | null;
  kmSaved: number | null;
  /** GMV of the month (PLN decimal string). */
  gmv: string | null;
  gmvDeltaPct: number | null;
  activeCompanies: number;
  newCompanies: number;
  /** True when at least one KPI is null → page shows the "Za mało danych" banner. */
  insufficientData: boolean;
}

/** GMV per month split by delivery outcome (stacked bar "GMV wg kategorii"). */
export interface GmvOutcomePoint {
  /** `YYYY-MM`. */
  month: string;
  delivered: number;
  inTransit: number;
  undelivered: number;
}

export interface CategoryShare {
  key: string;
  /** Category name (catalog data, not translated). */
  label: string;
  share: number;
}

export interface CategoryShares {
  items: number;
  slices: CategoryShare[];
}

export interface SellerScoreRow {
  companyId: string;
  name: string;
  /** S_s 0–100, `null` = NEW (no rating yet). */
  score: number | null;
  otif: number | null;
  disputeRate: number | null;
  orders90d: number;
}

/** Monthly GMV this year vs last year (SCR-700 "GMV dzienne" chart). */
export interface GmvTrendPoint {
  month: string;
  current: number;
  previous: number;
}

export interface NewCompaniesPoint {
  month: string;
  count: number;
}

// ------------------------------------------------------------------------------------------- SCR-731

export type StaffStatus = 'ACTIVE' | 'INVITED';

export interface PlatformStaffMember {
  id: string;
  name: string;
  email: string;
  roles: PlatformRoleCode[];
  status: StaffStatus;
  /** Polish grammatical gender of the status label ("Aktywna" / "Aktywny"). */
  gender: 'female' | 'male';
}

export interface InviteStaffInput {
  email: string;
  name: string;
  roles: PlatformRoleCode[];
}

export interface UpdateStaffRolesInput {
  staffId: string;
  roles: PlatformRoleCode[];
}

// ------------------------------------------------------------------------------------------- SCR-732

/** Read-only project parameters (vault 29 tariff, 41 risk rules, 40 commissions; change = config release, ADR-021). */
export interface PlatformSettings {
  tariff: {
    /** Margin m, percent. */
    marginPct: number;
    /** d_share 0–1. */
    dShare: number;
    /** Expected fill ŝ 0–1. */
    expectedFill: number;
    /** PLN decimal strings. */
    baseRatePerKm: string;
    baseRatePerHour: string;
  };
  risk: {
    /** R3: order amount > N × the buyer's average. */
    r3AmountMultiplier: number;
    /** R6: ≥ N invoices overdue > D days. */
    r6OverdueInvoices: number;
    r6OverdueDays: number;
    /** R7: IBAN changed less than N days ago. */
    r7IbanChangeDays: number;
    reviewSlaHours: number;
    autoCancelHours: number;
  };
  commissions: {
    defaultRatePct: number;
    minRatePct: number;
    maxRatePct: number;
    /** Day of month the commission invoice is issued. */
    invoicingDay: number;
  };
  operations: {
    /** `HH:mm` Europe/Warsaw. */
    orderCutoff: string;
    vrpRun: string;
    kybReverifyMonths: number;
  };
}
