export type { RfqItem } from '@/types/scm-domain';

export interface RfqItemPayload {
    sku?: string;
    productName: string;
    quantity: number;
    unitOfMeasure?: string;
    description?: string;
    allowAlternatives?: boolean;
}

export interface CreateRfqPayload {
    title: string;
    description?: string;
    category?: string;
    deadline: string; // ISO date string
    deliveryDate?: string;
    deliveryAddress?: string;
    deliveryCity?: string;
    budgetAmount?: number;
    budgetHidden?: boolean;
    currency?: string;
    paymentTerms?: string;
    items: RfqItemPayload[];
}

export interface BidItemPayload {
    rfqItemId: string;
    offeredSku?: string;
    productName?: string;
    quantity: number;
    unitPrice: number;
    isAlternative?: boolean;
    alternativeReason?: string;
    leadTimeDays?: number;
}

export interface SubmitBidPayload {
    totalPrice: number;
    currency?: string;
    deliveryDate?: string;
    paymentTerms?: string;
    validityDays?: number;
    notes?: string;
    items: BidItemPayload[];
}
