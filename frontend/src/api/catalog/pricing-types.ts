export interface PricingContract {
  id: string;
  contractNo: string;
  buyerName: string;
  buyerNip: string;
  sku: string;
  productName: string;
  basePrice: number;
  contractPrice: number;
  discountPercent: number;
  validUntil: string;
  status: 'ACTIVE' | 'EXPIRED';
}

export interface ContractLine {
  sku: string;
  name: string;
  quantity: number;
  unitPrice: number;
  discount: number;
}
