/**
 * Finance & risk workspace (Figma page 06, vault 82 §2.7): platform revenue, commission accruals and rates,
 * bank transfer reconciliation, manual refunds, buyer risk reviews (PF-09) and company risk scores.
 * Money is a decimal string (`"48300.00"`), dates are ISO strings.
 */

export type BuyerTier = 'A' | 'B' | 'C' | 'D';
export type KybRisk = 'LOW' | 'MEDIUM' | 'HIGH';

// ---------------------------------------------------------------------------------------- SCR-601

export interface PlatformFinanceMonth {
  /** `2026-11` */
  month: string;
  commission: number;
  logisticsMargin: number;
  other: number;
}

export interface PlatformFinanceSummary {
  /** `2026-11` */
  period: string;
  /** Last day with data (`2026-11-21`). */
  asOf: string;
  gmv: string;
  gmvDeltaPct: number;
  revenue: string;
  revenueDeltaPct: number;
  /** Take rate in percent (`4.77`). */
  takeRate: number;
  takeRateDeltaPp: number;
  takeRateTarget: [number, number];
  commissionInvoices: number;
  commissionInvoicesToIssue: number;
  months: PlatformFinanceMonth[];
  shortcuts: {
    accruals: number;
    accrualsPending: number;
    rateCategories: number;
    lastRateChange: string;
    unassignedTransfers: number;
    refundsToDo: number;
  };
}

// ---------------------------------------------------------------------------------------- SCR-602

export type CommissionStatus = 'ACCRUED' | 'INVOICED' | 'CORRECTION';

export interface CommissionAccrual {
  id: string;
  orderNumber: string;
  sellerName: string;
  /** Order value net (negative for a correction). */
  orderNet: string;
  /** Rate in percent (`5.0`). */
  rate: number;
  commission: string;
  invoiceNumber: string | null;
  status: CommissionStatus;
  /** `2026-11` */
  period: string;
  accruedAt: string;
}

// ---------------------------------------------------------------------------------- SCR-603 / DLG-601

export type CommissionRateStatus = 'ACTIVE' | 'SCHEDULED';

export interface CommissionRate {
  categoryId: string;
  category: string;
  rate: number;
  validFrom: string;
  status: CommissionRateStatus;
  /** Rate that applies until a scheduled change starts. */
  previousRate?: number;
  /** Sellers notified 7 days before the change (DLG-601 note). */
  sellerCount: number;
}

export interface CommissionRateChange {
  id: string;
  category: string;
  from: number;
  to: number;
  validFrom: string;
  by: string | null;
  scheduled: boolean;
}

export interface SetCommissionRateInput {
  categoryId: string;
  rate: number;
  validFrom: string;
}

// ---------------------------------------------------------------------------------------- SCR-604

export type BankTransferStatus = 'TO_ASSIGN' | 'NO_MATCH' | 'ASSIGNED';

export interface BankTransfer {
  id: string;
  bookedAt: string;
  senderAccount: string;
  senderName: string;
  amount: string;
  suggestedInvoice: string | null;
  assignedInvoice?: string | null;
  status: BankTransferStatus;
}

export interface BankTransferStats {
  lastImportAt: string;
  assigned7d: number;
  assigned7dAmount: string;
  overpayments: number;
  overpaymentsAmount: string;
  unassignedDelta: number;
}

export interface AssignTransferInput {
  transferId: string;
  invoiceNumber: string;
}

// ---------------------------------------------------------------------------------------- SCR-608

export type RefundStatus = 'TO_DO' | 'REFUNDED';

export interface ManualRefund {
  id: string;
  number: string;
  /** SPR/… (dispute) or ZAM/… (cancelled order). */
  basis: string;
  basisKind: 'DISPUTE' | 'CANCELLED_ORDER';
  buyerName: string;
  amount: string;
  cardLast4: string;
  status: RefundStatus;
  refundedAt?: string;
}

// ---------------------------------------------------------------------------------- SCR-605 / SCR-606

export type RiskReviewStatus = 'PENDING' | 'APPROVED' | 'REJECTED';
export type RiskRuleSeverity = 'CRITICAL' | 'HIGH';
export type ApproveCondition = 'NONE' | 'PREPAYMENT';
export type RejectReason = 'CREDIT_LIMIT' | 'PAYMENT_DELAYS' | 'SUSPECTED_FRAUD' | 'OTHER';

export interface RiskRuleHit {
  /** `R3` */
  code: string;
  label: string;
  detail: string;
  severity: RiskRuleSeverity;
}

export interface RiskScoreFactor {
  label: string;
  points: number;
}

export interface RiskFactorRow {
  factor: string;
  value: string;
  impact: number;
}

export interface RiskReview {
  /** Route id = order id (`ZAM/2026/11/0151`). */
  id: string;
  orderId: string;
  orderNumber: string;
  buyer: {
    companyId: string;
    name: string;
    nip: string;
    tier: BuyerTier;
    score: number;
    creditLimit: string;
    debt: string;
    paymentMethod: string;
  };
  sellerName: string;
  amountGross: string;
  rules: RiskRuleHit[];
  factors: RiskScoreFactor[];
  factorRows: RiskFactorRow[];
  /** When the order was held (SLA 4 h, auto-cancel 24 h from here). */
  heldAt: string;
  status: RiskReviewStatus;
  decision?: {
    at: string;
    by: string;
    condition?: ApproveCondition;
    reason?: RejectReason;
    comment: string;
  };
  /** `order` = mirrors a buyer purchase order in the fixture store (PF-09). */
  source: 'seed' | 'order';
}

export interface RiskQueueStats {
  medianDecisionMinutes: number;
  medianDeltaMinutes: number;
  approved7d: number;
  decided7d: number;
}

export interface ApproveRiskReviewInput {
  reviewId: string;
  condition: ApproveCondition;
  comment: string;
}

export interface RejectRiskReviewInput {
  reviewId: string;
  reason: RejectReason;
  message: string;
}

// ---------------------------------------------------------------------------------------- SCR-607

export interface CompanyRiskScore {
  companyId: string;
  name: string;
  nip: string;
  buyerTier: BuyerTier | null;
  kyb: KybRisk;
  /** Seller reliability S_s (sellers only). */
  sellerScore: number | null;
  /** Buyer score change, `null` = new company. */
  scoreChange: { from: number; to: number } | null;
  isNew: boolean;
  updatedAt: string;
}
