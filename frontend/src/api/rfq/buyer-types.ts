/**
 * Buyer side of RFQs (PF-02, SCR-113…121): my requests, the creation wizard, bids of all sellers, comparison,
 * the single counter-offer round and the award. Money and prices are API decimal strings; dates are ISO strings.
 */
import type { BidStatus } from './seller-types';

export type BuyerRfqStatus = 'DRAFT' | 'PUBLISHED' | 'CLOSED' | 'NEGOTIATING' | 'AWARDED' | 'CANCELLED';
/** Board scope (SCR-114 "Kto może składać oferty"). */
export type BuyerRfqScope = 'CATEGORIES' | 'INVITED' | 'PUBLIC';
export type BuyerRfqLineSource = 'CATALOG' | 'DESCRIPTIVE';
/** Award mode: one seller for everything ("Całość") or per line ("Po pozycjach"). */
export type BuyerAwardMode = 'Total' | 'PerItem';

export interface BuyerRfqLine {
  id: string;
  name: string;
  source: BuyerRfqLineSource;
  /** CATALOG: master product. */
  masterProductId: string | null;
  gtin: string | null;
  /** DESCRIPTIVE: free-text specification. */
  specification: string;
  /** Category path label ("Opakowania › Zabezpieczenia"); the first segment drives the board scope. */
  category: string;
  unit: string;
  quantity: number;
  /** Net target unit price; null = not set (warning, SCR-115 X1). */
  targetPrice: string | null;
  /** Catalog hint "4 oferty · najlepsza 17,20 zł" (null for descriptive lines). */
  market: { offers: number; best: string | null } | null;
}

export interface BuyerRfqParams {
  title: string;
  deadline: string | null;
  currency: string;
  scope: BuyerRfqScope;
  targetPriceVisible: boolean;
  partialQuantities: boolean;
  substitutesAllowed: boolean;
  awardPerLine: boolean;
  earlyAward: boolean;
}

export interface BuyerRfqQuestion {
  id: string;
  lineId: string | null;
  text: string;
  /** Asking company (the buyer sees who asked; other bidders do not). */
  author: string;
  askedAt: string | null;
  answer: string | null;
  answeredAt: string | null;
}

export interface BuyerBidLine {
  rfqLineId: string;
  /** Effective net unit price (the substitute's price when a substitute is offered). */
  unitPrice: string;
  quantity: number;
  /** Substitute with the seller's reason (score × 0,95). */
  substitute: { name: string; reason: string } | null;
  /** Product proposed for a descriptive line (mapping candidate at the award). */
  proposedProduct: { id: string; name: string } | null;
  /** MOQ of the bid's offer (I11: an award line is not less than it); null / absent = unknown, not checked. */
  moq?: number | null;
}

export interface BuyerBidDelivery {
  pallets: number;
  distanceKm: number;
  transport: string;
  fuelSurchargePct: number;
  fuelSurcharge: string;
  window: string;
  windowFee: string;
  total: string;
  /** Local estimate (logistic quote unavailable / draft), not a carrier quote (note 23 §4.1). Absent → logistic. */
  estimated?: boolean;
  /** Logistic quote id (`POST /logistics/quotes`); null for an estimate. */
  quoteId?: string | null;
  /** `GRAPHHOPPER` | `HAVERSINE` | `FALLBACK` (logistic) or `ESTIMATOR` (local formula). */
  source?: string;
  /** Requote model for a subset of lines: fixed part + part per line. Absent → proportional estimate. */
  base?: string;
  perLine?: Record<string, string>;
}

export interface BuyerBid {
  id: string;
  rfqId: string;
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  /** Seller reliability S_s 0–100. */
  reliability: number;
  onTimePct: number;
  claimsPct: number;
  leadTimeDays: number;
  submittedAt: string;
  validUntil: string | null;
  status: BidStatus;
  lines: BuyerBidLine[];
  delivery: BuyerBidDelivery;
  /** Validity passed — shown grey, cannot be awarded. */
  expired: boolean;
  /** Seller blocked by the platform (422 SELLER_BLOCKED at the award). */
  blocked: boolean;
}

export interface BuyerCounterLine {
  rfqLineId: string;
  name: string;
  offerPrice: string;
  buyerPrice: string;
}

export interface BuyerCounter {
  id: string;
  sellerId: string;
  sellerName: string;
  status: 'OPEN' | 'ANSWERED' | 'EXPIRED';
  createdAt: string;
  dueAt: string;
  lines: BuyerCounterLine[];
  comment: string;
}

/** Score weights (DRW-102); must sum to 1,00. */
export interface ScoreWeights {
  price: number;
  leadTime: number;
  completeness: number;
  reliability: number;
}

export interface AwardPlanLine {
  rfqLineId: string;
  sellerId: string;
  quantity: number;
  /** Descriptive lines: catalog product chosen at the award (required). */
  mappedProductId: string | null;
}

export interface BuyerAwardResult {
  at: string;
  mode: BuyerAwardMode;
  orderIds: string[];
  totalNet: string;
  /** Total of the best whole bid at the time of the award (savings KPI). */
  bestWholeNet: string | null;
  bestWholeSeller: string | null;
  targetNet: string;
  /** Lines whose reservation failed — open again ("Przydziel ponownie"). */
  failedLineIds: string[];
}

export interface BuyerRfq extends BuyerRfqParams {
  id: string;
  /** `ZO/2026/11/0018` */
  number: string;
  status: BuyerRfqStatus;
  createdAt: string;
  publishedAt: string | null;
  /** Top-level category of the lines (list filter). */
  category: string;
  deliveryLocationId: string;
  /** Requested delivery date for all lines. */
  deliveryBy: string | null;
  lines: BuyerRfqLine[];
  invitedSellerIds: string[];
  /** Sellers notified on publication ("14 sprzedawców z kategorii"). */
  reachCount: number;
  questions: BuyerRfqQuestion[];
  bids: BuyerBid[];
  /** The single negotiation round of the request (null = not used). */
  counter: BuyerCounter | null;
  weights: ScoreWeights;
  shortlist: string[];
  mode: BuyerAwardMode;
  /** Saved award plan (SCR-119 → SCR-120); null = use the best plan for `mode`. */
  plan: AwardPlanLine[] | null;
  /** Fresh delivery quote accepted in DLG-116 (net price per seller, valid 30 min). */
  deliveryRequote: { at: string; prices: Record<string, string> } | null;
  award: BuyerAwardResult | null;
  cancel: { reason: string; message: string; at: string } | null;
}

/** Seller directory row of SCR-116. */
export interface RfqSellerCandidate {
  id: string;
  name: string;
  city: string;
  nip: string | null;
  reliability: number;
  categories: string[];
  /** Master products the seller offers (coverage of catalog lines). */
  productIds: string[];
  /** Quotes free-text lines of its categories. */
  quotesDescriptive: boolean;
}

export interface BuyerRfqSummary {
  offers30d: number;
  avgOffersPerRfq: number;
  /** Awarded value vs target, percent points (negative = savings). */
  savingsVsTargetPct: number;
}

export interface SaveRfqDraftPayload {
  /** Omit to create the draft. */
  id?: string;
  params: BuyerRfqParams;
  lines: BuyerRfqLine[];
  invitedSellerIds: string[];
}

export interface SendCounterPayload {
  rfqId: string;
  sellerId: string;
  lines: { rfqLineId: string; price: string }[];
  comment: string;
  /** Answer window in hours (48). */
  hours: number;
}

export interface CancelRfqPayload {
  rfqId: string;
  reason: string;
  message: string;
}

export interface RfqEvaluationPatch {
  rfqId: string;
  weights?: ScoreWeights;
  shortlist?: string[];
  mode?: BuyerAwardMode;
  plan?: AwardPlanLine[] | null;
}

/** DLG-116 row: delivery quote from the bid vs the fresh quote for a future order. */
export interface DeliveryRequoteRow {
  sellerId: string;
  sellerName: string;
  linesCount: number;
  fromBid: string;
  current: string;
}

export interface AwardRfqPayload {
  rfqId: string;
  plan: AwardPlanLine[];
  mode: BuyerAwardMode;
}
