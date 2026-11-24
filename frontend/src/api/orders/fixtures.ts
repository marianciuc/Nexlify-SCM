import { createFixtureCollection } from '@/api/fixture-store';

import type { Order, RmaClaim } from './types';

// TODO(api): demo data until it is replaced by the Figma demo set (ZAM/2026/11/0142 …).
export const INITIAL_ORDERS: Order[] = [
    {
        id: '11111111-1111-1111-1111-111111111111',
        orderNumber: 'ORD-2026-0891',
        customerName: 'Baltic Retail Group Sp. z o.o.',
        status: 'SUBMITTED',
        totalAmount: 28450.0,
        currency: 'PLN',
        itemsCount: 140,
        deliveryCity: 'Warszawa',
        createdAt: '2 hours ago',
        items: [
            {
                sku: 'SKU-PAL-01',
                name: 'EPAL Euro-Pallet Standard (Pine Wood)',
                quantity: 100,
                unitPrice: 120.0,
                unit: 'pcs',
                brand: 'EPAL (European Pallet Association)',
                brandCode: 'EPAL',
                manufacturer: 'Drewnex Palety Sp. z o.o.',
                manufacturerCountry: 'Poland',
                dimensions: '1200×800×144 mm',
                weightKg: 25.0,
            },
            {
                sku: 'SKU-STR-05',
                name: 'Industrial Stretch Film 23mic',
                quantity: 40,
                unitPrice: 411.25,
                unit: 'rolls',
                brand: 'PlastChem Industrial',
                brandCode: 'PLASTCHEM',
                manufacturer: 'PlastChem Poly-Works Sp. k.',
                manufacturerCountry: 'Poland',
                dimensions: '500×120 mm',
                weightKg: 3.2,
            },
        ],
    },
    {
        id: '22222222-2222-2222-2222-222222222222',
        orderNumber: 'ORD-2026-0892',
        customerName: 'Silesia Freight & Logistics S.A.',
        status: 'RESERVED',
        totalAmount: 14200.5,
        currency: 'PLN',
        itemsCount: 10,
        deliveryCity: 'Katowice',
        createdAt: '5 hours ago',
        items: [
            {
                sku: 'SKU-HYD-02',
                name: 'Hydraulic Hand Pallet Truck 2.5t',
                quantity: 10,
                unitPrice: 1420.05,
                unit: 'units',
                brand: 'Jungheinrich AG',
                brandCode: 'JUNGHEINRICH',
                manufacturer: 'Jungheinrich Manufacturing N.V.',
                manufacturerCountry: 'Germany',
                dimensions: '1540×540×1230 mm',
                weightKg: 68.0,
            },
        ],
    },
    {
        id: '33333333-3333-3333-3333-333333333333',
        orderNumber: 'ORD-2026-0893',
        customerName: 'Pomerania Foods Sp. k.',
        status: 'SHIPPED',
        totalAmount: 67300.0,
        currency: 'PLN',
        itemsCount: 300,
        deliveryCity: 'Gdańsk',
        createdAt: 'Yesterday',
        items: [
            {
                sku: 'SKU-COL-09',
                name: 'Insulated Thermobox 60L Pharma/Food',
                quantity: 300,
                unitPrice: 224.33,
                unit: 'boxes',
                brand: 'Thermax Cold Chain Tech',
                brandCode: 'THERMAX',
                manufacturer: 'ThermaSafe Solutions S.A.',
                manufacturerCountry: 'France',
                dimensions: '600×400×380 mm',
                weightKg: 4.8,
            },
        ],
    },
];

export const INITIAL_CLAIMS: RmaClaim[] = [
    {
        id: 'rma-01',
        claimNumber: 'RMA-2026-003',
        orderNumber: 'ORD-2026-0891',
        supplierName: 'Drewnex Palety Sp. z o.o.',
        reason: 'Defective Pallet Boards (10 pcs cracked upon unloading)',
        claimAmountPln: 1200.0,
        reportedDate: '2026-09-24',
        status: 'APPROVED_CREDIT_NOTE',
        settlementType: 'Faktura Korygująca issued (-1,200 PLN)',
    },
    {
        id: 'rma-02',
        claimNumber: 'RMA-2026-004',
        orderNumber: 'ORD-2026-0892',
        supplierName: 'PlastChem Industrial Sp. k.',
        reason: 'Packaging seal puncture during freight',
        claimAmountPln: 822.5,
        reportedDate: '2026-09-25',
        status: 'PENDING_SUPPLIER',
        settlementType: 'Investigation in progress',
    },
];

export const ordersFixtures = createFixtureCollection<Order>(() => INITIAL_ORDERS);
export const claimsFixtures = createFixtureCollection<RmaClaim>(() => INITIAL_CLAIMS);
