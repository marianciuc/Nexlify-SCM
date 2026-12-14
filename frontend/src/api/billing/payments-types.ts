/** Stripe-backed payment of an order's invoices (GOODS + TRANSPORT), notes 11 / PF-07. */
export type PaymentMethod = 'card' | 'p24' | 'blik' | 'transfer';
export type PaymentStatus = 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
/** Outcome chosen on the (test) Stripe Checkout page. */
export type StripeOutcome = 'success' | 'failed' | 'cancelled';

export interface OrderPayment {
  id: string;
  orderId: string;
  orderNumber: string;
  sellerName: string;
  /** Gross amount, decimal string. */
  amount: string;
  method: PaymentMethod;
  status: PaymentStatus;
  /** Amount is lower than the balance (S: PARTIALLY_PAID). */
  partial: boolean;
  invoiceNumber: string;
  payerEmail: string;
  cardLast4?: string;
  createdAt: string;
  completedAt?: string;
  failureCode?: string;
}

export interface CreatePaymentInput {
  orderId: string;
  amount: string;
  method: PaymentMethod;
}
