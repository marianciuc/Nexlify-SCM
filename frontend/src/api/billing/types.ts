export type { Invoice } from '@/types/scm-domain';

export interface InvoiceItemPayload {
    sku: string;
    description: string;
    quantity: number;
    unitPriceNetto: number;
    vatRate: number;
}

export interface CreateInvoicePayload {
    orderId: string;
    buyerCompanyId: string;
    sellerCompanyId: string;
    currency?: string;
    paymentTerms?: string;
    items: InvoiceItemPayload[];
}
