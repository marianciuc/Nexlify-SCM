/**
 * Seller side of RFQs (PF-02, SCR-217…221): board of tenders addressed to me, my bids, counter-offers.
 * Money and prices are API decimal strings (`"17.00"`); dates are ISO strings.
 */

/** How the RFQ reached me: personal invitation, one of my categories, or public. */
export type SellerRfqScope = 'INVITATION' | 'CATEGORY' | 'PUBLIC';
export type SellerRfqStatus = 'PUBLISHED' | 'CLOSED' | 'NEGOTIATING' | 'AWARDED' | 'CANCELLED';

export interface SellerRfqLine {
  id: string;
  name: string;
  quantity: number;
  unit: string;
  /** ISO date — "do 5.12.2026". */
  deliveryBy: string;
  /** Descriptive line (no master product) — the seller must pick an offer. */
  descriptive: boolean;
  /** Auto-matched offer of mine (null = "Wymaga wyboru"). */
  matchedOfferId: string | null;
  /** Shown only when the buyer disclosed it. */
  targetPrice: string | null;
}

export interface SellerRfqQuestion {
  id: string;
  lineId: string | null;
  text: string;
  /** Asking company (other bidders are anonymous to the buyer, names visible in the demo copy). */
  author: string;
  answer: string | null;
  /** ISO timestamps (buyer view SCR-118); absent in older fixtures. */
  askedAt?: string;
  answeredAt?: string;
}

export interface SellerRfq {
  id: string;
  /** `ZO/2026/11/0018` */
  number: string;
  title: string;
  buyerName: string;
  buyerLegalName: string;
  buyerCity: string;
  deliveryAddress: string;
  scope: SellerRfqScope;
  status: SellerRfqStatus;
  category: string;
  deadline: string;
  currency: string;
  partialQuantities: boolean;
  substitutesAllowed: boolean;
  awardPerLine: boolean;
  negotiationRounds: number;
  targetPriceVisible: boolean;
  lines: SellerRfqLine[];
  questions: SellerRfqQuestion[];
}

export type BidStatus =
  | 'DRAFT'
  | 'SUBMITTED'
  | 'SHORTLISTED'
  | 'COUNTERED'
  | 'ACCEPTED'
  | 'PARTIALLY_ACCEPTED'
  | 'REJECTED'
  | 'WITHDRAWN'
  | 'EXPIRED';

export interface BidSubstitute {
  offerId: string;
  name: string;
  sku: string;
  reason: string;
  unitPrice: string;
}

export interface BidLine {
  rfqLineId: string;
  name: string;
  /** My offer used for the line (null while not chosen). */
  offerId: string | null;
  unitPrice: string;
  quantity: number;
  leadTimeDays: number;
  /** Skipped line (partial quantities allowed). */
  skipped?: boolean;
  substitute?: BidSubstitute | null;
}

export interface DeliveryQuote {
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
}

export interface SellerBid {
  id: string;
  rfqId: string;
  rfqNumber: string;
  rfqTitle: string;
  buyerName: string;
  status: BidStatus;
  lines: BidLine[];
  validUntil: string | null;
  warehouseId: string;
  notes: string;
  delivery: DeliveryQuote;
  /** Lines value + delivery (landed), decimal string. */
  total: string;
  submittedAt: string | null;
  /** Open counter-offer, if any. */
  counterId: string | null;
  /** Order created from the award (PARTIALLY_ACCEPTED / ACCEPTED). */
  orderNumber: string | null;
}

export type CounterAnswer = 'ACCEPT' | 'NEW_PRICE' | 'REJECT';
export type CounterStatus = 'OPEN' | 'ANSWERED' | 'EXPIRED';

export interface CounterLine {
  rfqLineId: string;
  name: string;
  myPrice: string;
  buyerPrice: string;
  quantity: number;
  /** Seller's unit cost (margin), never shown to the buyer. */
  unitCost: string;
}

export interface CounterLineAnswer {
  rfqLineId: string;
  answer: CounterAnswer;
  /** NEW_PRICE: price within [buyerPrice, myPrice]. */
  newPrice?: string;
}

export interface CounterOffer {
  id: string;
  bidId: string;
  rfqId: string;
  rfqTitle: string;
  buyerName: string;
  status: CounterStatus;
  dueAt: string;
  createdAt: string;
  lines: CounterLine[];
  /** Company margin policy shown next to the meter ("Min. marża (polityka)"). */
  policyMinMarginPct: number;
  answers: CounterLineAnswer[] | null;
  comment: string;
}

export interface SellerRfqBoardSummary {
  submitted30d: number;
  winRatePct: number;
  wonLines: number;
  wonValue: string;
}

export interface BidLinePayload {
  rfqLineId: string;
  offerId: string | null;
  unitPrice: string;
  quantity: number;
  leadTimeDays: number;
  skipped?: boolean;
  substitute?: BidSubstitute | null;
}

export interface SaveBidPayload {
  rfqId: string;
  lines: BidLinePayload[];
  validUntil: string | null;
  warehouseId: string;
  notes: string;
  /** `false` = Zapisz szkic. */
  submit: boolean;
}

export interface AnswerCounterPayload {
  counterId: string;
  answers: CounterLineAnswer[];
  comment: string;
}
