export type TransferStatus = 'DISPATCHED' | 'IN_TRANSIT' | 'RECEIVED';
export type EtaKind = 'TODAY' | 'TOMORROW' | 'DELIVERED';

export interface TransferOrder {
  id: string;
  transferNo: string;
  sourceHub: string;
  destinationHub: string;
  sku: string;
  productName: string;
  quantity: number;
  carrier: string;
  status: TransferStatus;
  initiatedBy: string;
  createdAt: string;
  eta: EtaKind;
  etaTime: string;
}
