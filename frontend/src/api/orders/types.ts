export type { Order, OrderItem, OrderStatus } from '@/types/scm-domain';

export interface OrderItemPayload {
    sku: string;
    productName: string;
    quantity: number;
    unitPrice: number;
}

export interface CreateOrderPayload {
    customerId?: string;
    supplierId?: string;
    deliveryAddress: string;
    deliveryCity: string;
    requestedDeliveryDate?: string;
    notes?: string;
    currency?: string;
    incoterms?: string;
    paymentTerms?: string;
    items: OrderItemPayload[];
}

export interface RmaClaim {
    id: string;
    claimNumber: string;
    orderNumber: string;
    supplierName: string;
    reason: string;
    claimAmountPln: number;
    reportedDate: string;
    status: 'PENDING_SUPPLIER' | 'APPROVED_CREDIT_NOTE' | 'REPLACEMENT_DISPATCHED';
    settlementType: string;
}
