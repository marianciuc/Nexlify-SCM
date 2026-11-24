import type { ContractLine, PricingContract } from './pricing-types';

// TODO(api): price contracts have no endpoint yet. Moved from routes/supplier/pricing.*.tsx.
export const INITIAL_CONTRACTS: PricingContract[] = [
  {
    id: 'prc-01',
    contractNo: 'PRC-2026-0081',
    buyerName: 'Baltic Retail Group Sp. z o.o.',
    buyerNip: '8522619472',
    sku: 'SKU-PAL-01',
    productName: 'EPAL Euro-Pallet Standard (Pine Wood)',
    basePrice: 120.0,
    contractPrice: 102.0,
    discountPercent: 15.0,
    validUntil: '2026-12-31',
    status: 'ACTIVE',
  },
  {
    id: 'prc-02',
    contractNo: 'PRC-2026-0094',
    buyerName: 'Pomerania Foods Sp. k.',
    buyerNip: '5832918471',
    sku: 'SKU-COL-09',
    productName: 'Insulated Thermobox 60L Pharma/Food Grade',
    basePrice: 224.33,
    contractPrice: 195.0,
    discountPercent: 13.1,
    validUntil: '2026-11-30',
    status: 'ACTIVE',
  },
  {
    id: 'prc-03',
    contractNo: 'PRC-2026-0042',
    buyerName: 'Silesia Freight & Logistics S.A.',
    buyerNip: '6342819401',
    sku: 'SKU-STR-05',
    productName: 'Industrial Stretch Film 23mic',
    basePrice: 411.25,
    contractPrice: 360.0,
    discountPercent: 12.5,
    validUntil: '2026-10-15',
    status: 'ACTIVE',
  },
];

export const MOCK_CONTRACT = {
  contractNo: 'PRC-2026-0081',
  buyerName: 'Baltic Retail Group Sp. z o.o.',
  buyerNip: '8522619472',
  currency: 'PLN',
  lines: [
    {
      sku: 'SKU-PAL-01',
      name: 'EPAL Euro-Pallet Standard (Pine Wood)',
      quantity: 250,
      unitPrice: 102.0,
      discount: 15.0,
    },
    {
      sku: 'SKU-STR-05',
      name: 'Industrial Stretch Film 23mic (Roll 300m)',
      quantity: 80,
      unitPrice: 360.0,
      discount: 12.5,
    },
  ] as ContractLine[],
};
