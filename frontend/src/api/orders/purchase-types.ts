import type { PriceSource } from '@/components/money/PriceSourceTag';
import type { TierLevel } from '@/components/status/TierBadge';
import type { OrderStatus } from '@/types/scm-domain';

/** Company delivery location (SCR-105.01, from SCR-805 Lokalizacje). */
export interface DeliveryLocation {
  id: string;
  name: string;
  address: string;
  city: string;
  hasGeo: boolean;
}

/** One cart line sent to the quote / place-orders endpoints. */
export interface PurchaseLineInput {
  offerId: string;
  quantity: number;
}

export interface DeliveryWindow {
  id: string;
  start: string;
  end: string;
  /** Delivery risk badge (LOW/MEDIUM/HIGH → Good/Mid/Bad). */
  risk: TierLevel;
  /** Window surcharge, net decimal; already included in the quote price. */
  surcharge: string;
  available: boolean;
}

/** DLG-102 decomposition of a delivery quote. */
export interface QuoteDetails {
  handlingUnits: string;
  vehicle: string;
  route: string;
  distanceSource: string;
  soloCost: string;
  soloSplit: string;
  share: string;
  coefficient: string;
  savings: string;
  savingsPercent: number;
}

/** Delivery quote for one seller group (SCR-105 card). */
/** Who carries the order (WS-6 §5.13): the platform fleet, or the seller's own fleet ("Dostawa własna"). */
export type DeliveryMode = 'PLATFORM' | 'SELLER';

/** Mirrors orders `Views.Delivery`: `carrierName` = the seller's name for `SELLER`, null for the platform. */
export interface OrderDelivery {
  mode: DeliveryMode;
  carrierName: string | null;
}

export interface SellerDeliveryQuote {
  quoteId: string;
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  linesCount: number;
  vehicle: string;
  earliestDate: string;
  windows: DeliveryWindow[];
  /** Selected by default (cheapest on-time window). */
  defaultWindowId: string;
  /** Net delivery price, decimal string. */
  price: string;
  /** FALLBACK: estimated distance, "Cena szacunkowa". */
  fallback: boolean;
  validUntil: string;
  details: QuoteDetails;
  /** WS-6: carrier of this quote; absent in older fixtures = the platform fleet. */
  delivery?: OrderDelivery;
}

export interface CheckoutQuote {
  quotes: SellerDeliveryQuote[];
  goodsNet: string;
  deliveryNet: string;
  totalNet: string;
  vat: string;
  totalGross: string;
}

export interface PlaceOrdersInput {
  locationId: string;
  lines: PurchaseLineInput[];
  /** Selected window per seller. */
  windows: Record<string, string>;
  /** Quote ids the buyer saw; a stale one returns 409 DELIVERY_QUOTE_CHANGED. */
  quoteIds: string[];
  /** DLG-103.01: accept the new delivery price. */
  acceptChangedQuote?: boolean;
}

export interface PurchaseOrderLine {
  offerId: string;
  masterProductId: string;
  productName: string;
  gtin: string;
  quantity: number;
  unit: string;
  unitPrice: string;
  priceSource: PriceSource;
  lineNet: string;
}

export interface OrderInvoiceRef {
  id: string;
  number: string;
  kind: 'GOODS' | 'TRANSPORT';
  gross: string;
  paid: string;
  status: 'ISSUED' | 'PARTIALLY_PAID' | 'PAID' | 'CANCELLED';
}

export interface OrderHistoryEntry {
  status: OrderStatus;
  at: string;
  /** "Anna Kowalska", "karta (Stripe)", "kurs TR-0412". */
  note: string;
}

export interface ProofOfDelivery {
  receivedBy: string;
  /** Printed name under the signature. */
  signatureName: string;
  /** SVG path of the captured signature (normalised to a 320×100 box). */
  signaturePath: string;
  at: string;
  gps: string;
  seal: string;
  handlingUnits: string;
  photos: number;
  shortage?: string;
}

export interface TrackingStop {
  id: string;
  name: string;
  kind: 'pickup' | 'stop' | 'destination';
  /** Pick-up / delivery time, or ETA when not done. */
  time: string;
  /** null = on time; minutes late otherwise. */
  delayMinutes: number | null;
  done: boolean;
  lat: number;
  lng: number;
}

export interface ShipmentTracking {
  shipmentNumber: string;
  tripNumber: string;
  vehicle: string;
  eta: string;
  window: { start: string; end: string };
  /** S: ETA outside the window — new window. */
  delay?: { newStart: string; newEnd: string; originalStart: string; originalEnd: string; /** Road causing the delay, e.g. S8. */ reason: string };
  /** S: map tiles unavailable — polyline only. */
  tilesUnavailable: boolean;
  path: Array<{ lat: number; lng: number }>;
  vehiclePosition: { lat: number; lng: number };
  stops: TrackingStop[];
}

export interface PurchaseDispute {
  number: string;
  status: 'OPEN' | 'UNDER_REVIEW' | 'RESOLVED_ACCEPTED' | 'RESOLVED_CREDIT' | 'RESOLVED_REFUND';
  reason: string;
  // Claim details (optional; the full dispute lives in the shared store api/disputes).
  openedAt?: string;
  offerId?: string;
  quantity?: number;
  description?: string;
  /** Gross value of the claimed quantity. */
  claimGross?: string;
}

/** Buyer order (SCR-106 rows, SCR-108). Money = decimal strings. */
export interface PurchaseOrder {
  id: string;
  number: string;
  checkoutGroupId: string;
  status: OrderStatus;
  /** Risk review flag shown next to the status (RISK_REVIEW banner). */
  riskReview: boolean;
  seller: { id: string; name: string; city: string; nip: string; score: number };
  placedAt: string;
  placedBy: string;
  location: DeliveryLocation;
  window: { start: string; end: string };
  lines: PurchaseOrderLine[];
  goodsNet: string;
  deliveryNet: string;
  vat: string;
  totalGross: string;
  paidGross: string;
  /** End of the payment window (48 h reservation). */
  paymentDueAt: string;
  invoices: OrderInvoiceRef[];
  history: OrderHistoryEntry[];
  shipment?: { number: string; trip: string; driver: string; deliveredAt?: string; receivedBy?: string };
  pod?: ProofOfDelivery;
  dispute?: PurchaseDispute;
  cancelReason?: string;
  /** PAYMENT_FAILED reason ("Karta odrzucona przez bank"). */
  paymentFailure?: string;
  /** ERP-import DRAFT waiting for the buyer's review (note 08 T2); absent otherwise. */
  importFlags?: ImportFlag[];
  /** WS-6: carrier of the order; absent in older fixtures = the platform fleet. */
  delivery?: OrderDelivery;
}

export type ImportFlag = 'PRICE_MISMATCH' | 'REVIEW';

export type CancelReason = 'demandChanged' | 'wrongItems' | 'betterOffer' | 'deliveryTooLate' | 'other';
export type DisputeReason = 'shortage' | 'damage' | 'mismatch' | 'other';

export interface OpenDisputeInput {
  orderId: string;
  reason: DisputeReason;
  offerId: string;
  quantity: number;
  description: string;
  attachments: string[];
}
