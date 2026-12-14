/**
 * Platform operator domain (workspace 07 Platforma): KYB verification cases (vault 37) and catalog
 * moderation proposals (vault 33 §4). Shapes follow the documented endpoints; fixtures only until the
 * services expose them.
 */

// ------------------------------------------------------------------------------------------------ KYB

export type KybCapability = 'BUY' | 'SELL';
/** 37 §5 tiers: LOW < 20, MEDIUM 20–59, HIGH ≥ 60. */
export type KybRiskTier = 'LOW' | 'MEDIUM' | 'HIGH';
export type KybCaseType = 'INITIAL' | 'REVERIFICATION';
/** Case lifecycle: `kyb` status machine codes (81 §3) + `NEEDS_INFO` (DLG-711 "Uzupełnienie"). */
export type KybCaseStatus = 'PENDING' | 'NEEDS_INFO' | 'VERIFIED' | 'REJECTED' | 'REVERIFICATION_DUE' | 'BLOCKED';
export type KybRegistry = 'VAT_WHITELIST' | 'REGON' | 'KRS' | 'VIES';
/** Same values as the Figma RegistryCheckCard `State`. */
export type KybRegistryState = 'OK' | 'Mismatch' | 'Unavailable' | 'Pending';

/** Registry result field; `key` → `admin.verification.registry.field.<key>`. */
export interface KybRegistryField {
  key: 'statusVat' | 'account' | 'status' | 'pkd' | 'legalForm' | 'representation' | 'vatEu' | 'validity';
  value: string | null;
  mono?: boolean;
  mismatch?: boolean;
}

export interface KybRegistryCheck {
  registry: KybRegistry;
  state: KybRegistryState;
  fields: KybRegistryField[];
  /** ISO — last successful check or last attempt (Unavailable). */
  checkedAt: string | null;
}

export type KybDocumentStatus = 'done' | 'missing' | 'rejected';
export interface KybDocument {
  id: string;
  /** `admin.verification.document.type.<type>` */
  type: 'KRS_EXTRACT' | 'NIP_REGON' | 'POWER_OF_ATTORNEY' | 'BANK_CONFIRMATION';
  status: KybDocumentStatus;
  fileName?: string;
  /** Rejection reason / requirement shown under the title (Polish from the API). */
  note?: string;
  /** Set when the file is stored: downloadable via `GET /verification/cases/{caseId}/documents/{id}`. */
  mime?: string;
  sizeBytes?: number;
}

/** 37 §5 flag codes. `REGISTRY_INACTIVE` / `LIQUIDATION_OR_INSOLVENCY` (100 pts) block APPROVE. */
export type KybFlagCode =
  | 'REGISTRY_INACTIVE'
  | 'LIQUIDATION_OR_INSOLVENCY'
  | 'VAT_NOT_ACTIVE_SELLER'
  | 'IBAN_NOT_WHITELISTED'
  | 'NAME_MISMATCH'
  | 'ADDRESS_MISMATCH'
  | 'YOUNG_COMPANY'
  | 'NOT_REPRESENTATIVE'
  | 'VIES_INVALID'
  | 'REGISTRY_UNAVAILABLE';

export interface KybRiskFactor {
  code: KybFlagCode | 'MANAGEMENT_CHANGE' | 'LOW_CAPITAL' | 'ACTIVE_VAT' | 'IBAN_WHITELISTED';
  /** Factor description from the scoring service (Polish). */
  label: string;
  points: number;
}

export interface KybDecision {
  capabilities: KybCapability[];
  tier: KybRiskTier;
  /** ISO date of the next re-verification (default +12 months). */
  reverifyAt: string;
  note?: string;
  decidedAt: string;
}

export interface KybCase {
  id: string;
  companyId: string;
  companyName: string;
  /** Short name used in dialog titles ("Hurtownia Bracia Nowak"). */
  shortName: string;
  nip: string;
  requestedCapabilities: KybCapability[];
  type: KybCaseType;
  status: KybCaseStatus;
  submittedAt: string;
  slaDueAt: string;
  iban: string;
  ibanWhitelisted: boolean;
  /** Representatives from KRS (DLG-711 message prefill). */
  representatives: string[];
  registries: KybRegistryCheck[];
  documents: KybDocument[];
  riskFactors: KybRiskFactor[];
  /** Flags ≥ 100 pts — APPROVE returns 422 KYB_BLOCKING_FLAG while present. */
  blockingFlag?: { code: KybFlagCode; detail: string } | null;
  decision?: KybDecision | null;
  rejection?: { reason: KybRejectReason; message: string; decidedAt: string } | null;
  infoRequest?: { documents: KybDocument['type'][]; message: string; dueAt: string } | null;
}

export interface KybQueueStats {
  pending: number;
  /** Pending cases with less than 6 h of SLA left. */
  pendingUrgent: number;
  verified7d: number;
  verifiedDeltaPct: number;
  rejected7d: number;
  rejectedDelta: number;
  /** Median handling time in minutes. */
  medianMinutes: number;
  medianDeltaPct: number;
}

export type KybRejectReason = 'KRS_MISMATCH' | 'REGISTRY_INACTIVE' | 'DOCUMENTS_INVALID' | 'FRAUD_SUSPECTED' | 'OTHER';

export interface ApproveKybInput {
  caseId: string;
  capabilities: KybCapability[];
  tier: KybRiskTier;
  reverifyAt: string;
  note?: string;
}

export interface RequestKybInfoInput {
  caseId: string;
  documents: KybDocument['type'][];
  message: string;
  dueInDays: number;
}

export interface RejectKybInput {
  caseId: string;
  reason: KybRejectReason;
  message: string;
}

// ----------------------------------------------------------------------------------------- moderation

/** `productProposal` status machine codes (81 §3) shown in the moderation queue. */
export type ProposalStatus = 'IN_REVIEW' | 'PROVISIONAL_CREATED' | 'APPROVED' | 'LINKED' | 'REJECTED';

export interface ProposalAttributes {
  /** Capacity in litres (decimal string). */
  volumeL: string | null;
  ph: string | null;
  weightKg: string | null;
}

export interface ProposalCandidate {
  productId: string;
  name: string;
  gtin: string;
  /** Similarity score 0–1. */
  similarity: number;
  attributes: ProposalAttributes;
  /** Linking here would close a merge cycle (422 MERGE_CYCLE). */
  mergeCycle?: boolean;
}

export interface ProductProposal {
  id: string;
  name: string;
  gtin: string;
  sellerName: string;
  sellerScore: number;
  status: ProposalStatus;
  /** Highest candidate similarity (0–1). */
  duplicateScore: number;
  /** Orders placed on the provisional product (null = not on sale). */
  salesCount: number | null;
  activeOffers: number;
  ordersInProgress: number;
  /** ISO date of the first sale (provisional). */
  onSaleSince: string | null;
  submittedAt: string;
  slaDueAt: string;
  brand: string;
  categoryId: string;
  /** e.g. ['Chemia', 'Środki czyszczące'] */
  categoryPath: string[];
  unit: string;
  palletQty: number;
  sdsAttached: boolean;
  attributes: ProposalAttributes;
  candidates: ProposalCandidate[];
  photos: { fileName: string; sizeMb: string }[];
  resolution?: {
    decidedAt: string;
    linkedProductId?: string;
    reason?: ProposalRejectReason;
    comment?: string;
  } | null;  /** Fixture mode: the seller's proposal and offer behind it (the decision goes back to SCR-212 / SCR-202). */
  source?: { sellerProposalId: string; offerId: string };
}

export interface ModerationStats {
  inQueue: number;
  provisionalOnSale: number;
  duplicates: number;
  overdue: number;
  approved7d: number;
  linked7d: number;
}

export type ProposalRejectReason = 'DUPLICATE' | 'INCOMPLETE' | 'POLICY' | 'WRONG_CATEGORY' | 'OTHER';

export interface CatalogCategoryOption {
  id: string;
  path: string[];
}

export interface ApproveProposalInput {
  proposalId: string;
  name: string;
  categoryId: string;
  volumeL: string;
}

export interface LinkProposalInput {
  proposalId: string;
  targetProductId: string;
}

export interface RejectProposalInput {
  proposalId: string;
  reason: ProposalRejectReason;
  comment: string;
}
