/**
 * Shared dispute store (spory) — one store for the buyer side (DLG-106 Zgłoś spór, SCR-122 Reklamacje) and the
 * platform moderator (SCR-723 Spory, SCR-724 Spór — rozstrzygnięcie, DLG-721). Flow: vault 40-Flows/42 §2.
 *
 * Lifecycle (one dispute per order — 409 DISPUTE_EXISTS; buyer window 72 h after delivery — 409 DISPUTE_WINDOW_CLOSED):
 *   OPEN ──(moderator takes the case)──▶ UNDER_REVIEW ──▶ RESOLVED_ACCEPTED | RESOLVED_CREDIT | RESOLVED_REFUND
 *
 * Contract for the buyer side:
 * - fixture mode: call `registerDispute(input)` (api/disputes/fixtures.ts) from the buyer "open dispute" mutation
 *   after the order store is updated; it returns the created `Dispute` (number SPR/yyyy/mm/nnnn) and throws
 *   `ApiError 409 DISPUTE_EXISTS` when the order already has one. Then invalidate `disputeKeys.all`.
 * - read: `useDisputesQuery({ buyerCompanyId? , orderId? })`, `useDisputeQuery(idOrNumber)`, `findDisputeByOrder(orderId)`.
 * - real API (TODO(api)): `GET /api/v1/disputes`, `GET /api/v1/disputes/{id}`, `POST /api/v1/orders/{id}/disputes`,
 *   `POST /api/v1/disputes/{id}/assign`, `POST /api/v1/disputes/{id}/resolution` (08 §6) — not implemented yet.
 * Money = decimal strings (gross, PLN).
 */

export type DisputeStatus = 'OPEN' | 'UNDER_REVIEW' | 'RESOLVED_ACCEPTED' | 'RESOLVED_CREDIT' | 'RESOLVED_REFUND';

/** Same codes as the buyer DLG-106 form (`DisputeReason` in api/orders/purchase-types.ts). */
export type DisputeReason = 'shortage' | 'damage' | 'mismatch' | 'other';

/** 42 §2: ACCEPT = claim rejected (no change), CREDIT = credit note, REFUND = full refund (order cancelled). */
export type DisputeDecision = 'ACCEPT' | 'CREDIT' | 'REFUND';

export interface DisputeParty {
  companyId: string;
  name: string;
}

export interface DisputeInvoiceLine {
  name: string;
  quantity: number;
  unitPriceNet: string;
  vatRate: number;
  net: string;
  vat: string;
  gross: string;
}

export interface DisputeDeliveryEvidence {
  podAt: string;
  signedBy: string;
  /** Shortage / damage noted on the PoD ("Paleta 2 · 2 szt. · uszkodzone opakowanie"). */
  podNote?: string;
  seal: string;
  sealIntact: boolean;
  gpsDistanceM: number;
  trip: string;
  driver: string;
  shipmentNumber: string;
  /** SVG path of the signature (320×100 box) — DLG-107 viewer. */
  signaturePath: string;
  photos: number;
  handlingUnits: string;
}

export interface DisputeResolution {
  decision: DisputeDecision;
  /** Gross correction / refund amount; "0.00" for ACCEPT. */
  amount: string;
  justification: string;
  /** FK/… credit note (CREDIT, REFUND). */
  creditNoteNumber?: string;
  resolvedAt: string;
  resolvedBy: string;
}

export interface Dispute {
  /** = number (SPR/2026/11/0007); URL-encode it in routes. */
  id: string;
  number: string;
  orderId: string;
  orderNumber: string;
  buyer: DisputeParty;
  seller: DisputeParty;
  reason: DisputeReason;
  status: DisputeStatus;
  /** Buyer statement (quoted on SCR-724). */
  buyerStatement: string;
  claimQuantity: number;
  /** Claimed gross amount. */
  claimAmount: string;
  buyerPhotos: number;
  sellerStatement?: string;
  /** Seller's proposal ("korekta faktury"). */
  sellerProposal?: DisputeDecision;
  /** Seller's evidence document (WZ/…). */
  sellerEvidence?: string;
  invoice: { number: string; totalGross: string; line: DisputeInvoiceLine };
  delivery?: DisputeDeliveryEvidence;
  openedAt: string;
  /** Resolution deadline (48 h SLA). */
  slaDueAt: string;
  /** End of the seller's payment window (payout held while the dispute is open). */
  paymentWindowEndsAt?: string;
  assignee?: string;
  resolution?: DisputeResolution;
}

export interface DisputeStats {
  open: number;
  overdue: number;
  /** Mean resolution time this month, hours. */
  avgResolutionHours: number;
  avgResolutionDeltaHours: number;
  /** Sum of claimAmount of open disputes. */
  amountOpen: string;
  creditsThisMonth: number;
  creditsAmountThisMonth: string;
}

export interface DisputesFilter {
  buyerCompanyId?: string;
  sellerCompanyId?: string;
  orderId?: string;
}

/** Buyer DLG-106 → store. */
export interface RegisterDisputeInput {
  orderId: string;
  orderNumber: string;
  buyer: DisputeParty;
  seller: DisputeParty;
  reason: DisputeReason;
  description: string;
  quantity: number;
  claimAmount: string;
  invoice?: Dispute['invoice'];
  photos?: number;
}

export interface ResolveDisputeInput {
  disputeId: string;
  decision: DisputeDecision;
  amount: string;
  justification: string;
}
