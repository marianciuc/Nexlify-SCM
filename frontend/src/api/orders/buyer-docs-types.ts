import type { Dispute } from '@/api/disputes/types';

import type { PurchaseOrder } from './purchase-types';

/**
 * Buyer documents derived from the purchase-order store (wave 3, SCR-101 / 109 / 110 / 122–125): invoices follow
 * the orders' payments, disputes come from DLG-106, so checkout / RFQ-award orders show up everywhere.
 */

export type BuyerInvoiceKind = 'GOODS' | 'TRANSPORT' | 'CORRECTION';
export type BuyerInvoiceStatus = 'ISSUED' | 'PARTIALLY_PAID' | 'PAID' | 'OVERDUE' | 'CANCELLED' | 'CORRECTED';

export interface InvoiceParty {
  name: string;
  nip: string;
  iban: string;
}

export interface BuyerInvoiceLine {
  name: string;
  quantity: number;
  unit: string;
  /** Net unit price, decimal string. */
  unitPrice: string;
  vatRate: number;
  net: string;
}

export interface BuyerInvoicePayment {
  id: string;
  at: string;
  method: 'card' | 'p24' | 'blik' | 'transfer';
  reference: string;
  amount: string;
  status: 'BOOKED' | 'PENDING';
}

export interface BuyerInvoiceCorrection {
  number: string;
  /** Negative gross amount. */
  gross: string;
  at: string;
  disputeNumber: string;
}

/** SCR-109 row / SCR-110. Money = decimal strings (gross unless stated). */
export interface BuyerInvoice {
  /** = number (FV/…, FK/…); the route param. */
  id: string;
  number: string;
  kind: BuyerInvoiceKind;
  issuer: InvoiceParty;
  orderId: string;
  orderNumber: string;
  sellerName: string;
  issuedAt: string;
  saleDate: string;
  dueAt: string | null;
  lines: BuyerInvoiceLine[];
  net: string;
  vat: string;
  gross: string;
  paid: string;
  balance: string;
  status: BuyerInvoiceStatus;
  payments: BuyerInvoicePayment[];
  corrections: BuyerInvoiceCorrection[];
  /** FK only: the invoice it corrects. */
  correctsNumber?: string;
  ksef: string;
  /** The order can be paid now (DLG-108). */
  payable: boolean;
}

/** Shared dispute store (api/disputes) status codes. */
export type DisputeStatus = Dispute['status'];

export interface DisputeMessage {
  id: string;
  author: string;
  role: 'buyer' | 'seller' | 'moderator';
  at: string;
  text: string;
}

/** SCR-122 row / SCR-123. */
export interface BuyerDispute {
  /** = number (SPR/…). */
  id: string;
  number: string;
  status: DisputeStatus;
  reason: string;
  orderId: string;
  orderNumber: string;
  /** The order is in the buyer's purchase store (link to SCR-108). */
  hasOrder: boolean;
  sellerName: string;
  productName: string;
  quantity: number;
  unit: string;
  claimGross: string;
  resolutionGross: string | null;
  correctionNumber: string | null;
  openedAt: string;
  updatedAt: string;
  /** Photos attached by the buyer (DLG-106). */
  buyerPhotos: number;
  description: string;
  /** Moderator's decision time (resolved states). */
  resolvedAt: string | null;
  /** Case owner / decision maker (moderator). */
  moderator: string | null;
  sellerStatement: string | null;
  /** Delivery evidence (PoD) from the dispute file. */
  delivery: Dispute['delivery'] | null;
  messages: DisputeMessage[];
}

export interface BuyerDisputeDetail {
  dispute: BuyerDispute;
  /** The buyer order, when it is in the purchase store. */
  order: PurchaseOrder | null;
}

export interface AddDisputeCommentInput {
  disputeId: string;
  text: string;
}

export type PriceAgreementStatus = 'ACTIVE' | 'EXPIRING' | 'EXPIRED';

/** SCR-124 Umowy cenowe (read only). */
export interface PriceAgreement {
  id: string;
  number: string;
  sellerName: string;
  masterProductId: string;
  productName: string;
  /** Net unit price, decimal string. */
  price: string;
  catalogPrice: string;
  minQuantity: number;
  unit: string;
  validFrom: string;
  validTo: string;
  status: PriceAgreementStatus;
  signedBy: string;
  terms: string;
}

export type DashboardPeriod = '7' | '30' | '90';

/** SCR-101 analytics block (analytics service). `null` = "za mało danych". */
export interface BuyerDashboardAnalytics {
  period: DashboardPeriod;
  /** No orders in the period (E1). */
  empty: boolean;
  savings: string | null;
  savingsDeltaPct: number | null;
  savingsByOrder: Array<{ orderId: string; orderNumber: string; sellerName: string; savings: string }>;
  otifPct: number | null;
  otifOnTime: number;
  otifTotal: number;
  leadTimeDays: number | null;
  fastestSeller: { name: string; days: number } | null;
  /** Sellers with too few deliveries for a lead time. */
  noDataSellers: string[];
  months: Array<{ month: string; value: number }>;
}

/** SCR-125: own KYB tier and credit tier A–D (no factors). */
export interface BuyerCreditProfile {
  kybRisk: 'LOW' | 'MEDIUM' | 'HIGH';
  kybVerified: boolean;
  tier: 'A' | 'B' | 'C' | 'D';
  paymentWindowHours: number;
}
