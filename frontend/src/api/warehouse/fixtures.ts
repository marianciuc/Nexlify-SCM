import type { TransferOrder } from './types';

// TODO(api): inter-warehouse transfers (MM) have no endpoint yet. Moved from routes/supplier/inventory.transfers.tsx.
export const INITIAL_TRANSFERS: TransferOrder[] = [
  {
    id: 'trf-01',
    transferNo: 'TRF-2026-0812',
    sourceHub: 'Central DC Warszawa (WH-WAW-01)',
    destinationHub: 'Silesia Logistics Hub Katowice (WH-KTW-03)',
    sku: 'SKU-PAL-01',
    productName: 'EPAL Euro-Pallet Standard',
    quantity: 300,
    carrier: 'Nexlify Inter-DC Shuttle #4',
    status: 'IN_TRANSIT',
    initiatedBy: 'A. Kowalska',
    createdAt: '2026-10-06',
    eta: 'TODAY',
    etaTime: '17:30',
  },
  {
    id: 'trf-02',
    transferNo: 'TRF-2026-0813',
    sourceHub: 'Central DC Warszawa (WH-WAW-01)',
    destinationHub: 'Port Logistics Hub Szczecin (WH-SZC-02)',
    sku: 'SKU-STR-05',
    productName: 'Industrial Stretch Film 23mic',
    quantity: 120,
    carrier: 'Baltic Shuttle Line',
    status: 'RECEIVED',
    initiatedBy: 'M. Nowak',
    createdAt: '2026-10-03',
    eta: 'DELIVERED',
    etaTime: '',
  },
];
