import { createFixtureCollection } from '@/api/fixture-store';

import type { Brand, CategoryNode, Manufacturer, StockItem } from './types';

// TODO(api): legacy demo catalog; to be replaced by the Figma demo set (ChemPol S.A. offers).
export const INITIAL_CATEGORIES: CategoryNode[] = [
    {
        id: 'cat-pkg',
        name: 'Packaging & Cargo Units',
        slug: 'packaging-cargo-units',
        isActive: true,
        sortOrder: 1,
        children: [
            {
                id: 'cat-pkg-pallets',
                name: 'Euro Pallets & Wooden Units (EPAL, CP)',
                slug: 'euro-pallets-wooden',
                parentId: 'cat-pkg',
                parentName: 'Packaging & Cargo Units',
                isActive: true,
                sortOrder: 1,
            },
            {
                id: 'cat-pkg-plastic',
                name: 'Plastic & Heavy-Duty Pallets',
                slug: 'plastic-heavy-duty-pallets',
                parentId: 'cat-pkg',
                parentName: 'Packaging & Cargo Units',
                isActive: true,
                sortOrder: 2,
            },
            {
                id: 'cat-pkg-ibc',
                name: 'Containers & IBC Tanks',
                slug: 'containers-ibc-tanks',
                parentId: 'cat-pkg',
                parentName: 'Packaging & Cargo Units',
                isActive: true,
                sortOrder: 3,
            },
        ],
    },
    {
        id: 'cat-supplies',
        name: 'Packaging Supplies',
        slug: 'packaging-supplies',
        isActive: true,
        sortOrder: 2,
        children: [
            {
                id: 'cat-supplies-film',
                name: 'Industrial Stretch Film & Wrap',
                slug: 'stretch-film-wrap',
                parentId: 'cat-supplies',
                parentName: 'Packaging Supplies',
                isActive: true,
                sortOrder: 1,
            },
            {
                id: 'cat-supplies-strapping',
                name: 'PP/PET Strapping & Security Tape',
                slug: 'strapping-security-tape',
                parentId: 'cat-supplies',
                parentName: 'Packaging Supplies',
                isActive: true,
                sortOrder: 2,
            },
        ],
    },
    {
        id: 'cat-mhe',
        name: 'Material Handling Equipment',
        slug: 'material-handling-equipment',
        isActive: true,
        sortOrder: 3,
        children: [
            {
                id: 'cat-mhe-pallet-trucks',
                name: 'Hydraulic & Electric Pallet Trucks',
                slug: 'pallet-trucks',
                parentId: 'cat-mhe',
                parentName: 'Material Handling Equipment',
                isActive: true,
                sortOrder: 1,
            },
            {
                id: 'cat-mhe-stackers',
                name: 'Forklifts & Electric Stackers',
                slug: 'forklifts-stackers',
                parentId: 'cat-mhe',
                parentName: 'Material Handling Equipment',
                isActive: true,
                sortOrder: 2,
            },
        ],
    },
    {
        id: 'cat-cold',
        name: 'Cold Chain Equipment',
        slug: 'cold-chain-equipment',
        isActive: true,
        sortOrder: 4,
        children: [
            {
                id: 'cat-cold-thermoboxes',
                name: 'Insulated Thermoboxes & Shippers',
                slug: 'insulated-thermoboxes',
                parentId: 'cat-cold',
                parentName: 'Cold Chain Equipment',
                isActive: true,
                sortOrder: 1,
            },
            {
                id: 'cat-cold-loggers',
                name: 'Temperature Data Loggers & IoT Sensors',
                slug: 'data-loggers-iot',
                parentId: 'cat-cold',
                parentName: 'Cold Chain Equipment',
                isActive: true,
                sortOrder: 2,
            },
        ],
    },
];

export const INITIAL_BRANDS: Brand[] = [
    { id: 'b-epal', code: 'EPAL', name: 'EPAL (European Pallet Association)', website: 'https://www.epal-pallets.org', isActive: true },
    { id: 'b-plastchem', code: 'PLASTCHEM', name: 'PlastChem Industrial', website: 'https://plastchem.eu', isActive: true },
    { id: 'b-jungheinrich', code: 'JUNGHEINRICH', name: 'Jungheinrich AG', website: 'https://www.jungheinrich.com', isActive: true },
    { id: 'b-thermax', code: 'THERMAX', name: 'Thermax Cold Chain Tech', website: 'https://thermax-cold.com', isActive: true },
    { id: 'b-toyota', code: 'TOYOTA', name: 'Toyota Material Handling', website: 'https://toyota-forklifts.eu', isActive: true },
    { id: 'b-signode', code: 'SIGNODE', name: 'Signode Industrial Group', website: 'https://signode.com', isActive: true },
];

export const INITIAL_MANUFACTURERS: Manufacturer[] = [
    { id: 'm-drewnex', code: 'DREWNEX', name: 'Drewnex Palety Sp. z o.o.', country: 'Poland', website: 'https://drewnex.pl', contactEmail: 'sales@drewnex.pl', isActive: true },
    { id: 'm-plastchem', code: 'PLASTCHEM-MFG', name: 'PlastChem Poly-Works Sp. k.', country: 'Poland', website: 'https://plastchem.eu', contactEmail: 'b2b@plastchem.eu', isActive: true },
    { id: 'm-jungheinrich-de', code: 'JUNG-DE', name: 'Jungheinrich Manufacturing N.V.', country: 'Germany', website: 'https://jungheinrich.com', contactEmail: 'info@jungheinrich.com', isActive: true },
    { id: 'm-thermasafe', code: 'THERMASAFE', name: 'ThermaSafe Solutions S.A.', country: 'France', website: 'https://thermasafe.fr', contactEmail: 'orders@thermasafe.fr', isActive: true },
    { id: 'm-logitech', code: 'LOGITECH-IND', name: 'LogiTech Nordics AB', country: 'Sweden', website: 'https://logitech-nordics.se', contactEmail: 'support@logitech-nordics.se', isActive: true },
];

export const INITIAL_STOCK: StockItem[] = [
    {
        id: '1',
        sku: 'SKU-PAL-01',
        name: 'EPAL Euro-Pallet Standard (Pine)',
        category: 'Packaging & Cargo Units',
        categoryId: 'cat-pkg',
        subcategory: 'Euro Pallets & Wooden Units (EPAL, CP)',
        subcategoryId: 'cat-pkg-pallets',
        brand: 'EPAL (European Pallet Association)',
        brandId: 'b-epal',
        manufacturer: 'Drewnex Palety Sp. z o.o.',
        manufacturerId: 'm-drewnex',
        warehouse: 'Central DC Warszawa (WH-WAW-01)',
        quantityAvailable: 1850,
        quantityReserved: 100,
        unit: 'pcs',
        unitPrice: 120.0,
        status: 'IN_STOCK',
        dimensions: '1200x800x144 mm',
        weightKg: 25.0,
    },
    {
        id: '2',
        sku: 'SKU-STR-05',
        name: 'Industrial Stretch Film 23mic (Roll 300m)',
        category: 'Packaging Supplies',
        categoryId: 'cat-supplies',
        subcategory: 'Industrial Stretch Film & Wrap',
        subcategoryId: 'cat-supplies-film',
        brand: 'PlastChem Industrial',
        brandId: 'b-plastchem',
        manufacturer: 'PlastChem Poly-Works Sp. k.',
        manufacturerId: 'm-plastchem',
        warehouse: 'Central DC Warszawa (WH-WAW-01)',
        quantityAvailable: 420,
        quantityReserved: 40,
        unit: 'rolls',
        unitPrice: 411.25,
        status: 'IN_STOCK',
        dimensions: '500x120 mm',
        weightKg: 3.2,
    },
    {
        id: '3',
        sku: 'SKU-HYD-02',
        name: 'Hydraulic Hand Pallet Truck 2.5t',
        category: 'Material Handling Equipment',
        categoryId: 'cat-mhe',
        subcategory: 'Hydraulic & Electric Pallet Trucks',
        subcategoryId: 'cat-mhe-pallet-trucks',
        brand: 'Jungheinrich AG',
        brandId: 'b-jungheinrich',
        manufacturer: 'Jungheinrich Manufacturing N.V.',
        manufacturerId: 'm-jungheinrich-de',
        warehouse: 'Port Logistics Hub Szczecin (WH-SZC-02)',
        quantityAvailable: 18,
        quantityReserved: 10,
        unit: 'units',
        unitPrice: 1420.05,
        status: 'LOW_STOCK',
        dimensions: '1540x540x1230 mm',
        weightKg: 68.0,
    },
    {
        id: '4',
        sku: 'SKU-COL-09',
        name: 'Insulated Thermobox 60L Pharma/Food',
        category: 'Cold Chain Equipment',
        categoryId: 'cat-cold',
        subcategory: 'Insulated Thermoboxes & Shippers',
        subcategoryId: 'cat-cold-thermoboxes',
        brand: 'Thermax Cold Chain Tech',
        brandId: 'b-thermax',
        manufacturer: 'ThermaSafe Solutions S.A.',
        manufacturerId: 'm-thermasafe',
        warehouse: 'Central DC Warszawa (WH-WAW-01)',
        quantityAvailable: 850,
        quantityReserved: 300,
        unit: 'boxes',
        unitPrice: 224.33,
        status: 'IN_STOCK',
        dimensions: '600x400x380 mm',
        weightKg: 4.8,
    },
];

// ---- Enriched buyer catalog (moved from lib/demo-catalog.ts) ----
export interface EnhancedStockItem {
  id: string;
  sku: string;
  name: string;
  category: string;
  categoryId?: string;
  subcategory?: string;
  subcategoryId?: string;
  brand?: string;
  brandId?: string;
  manufacturer?: string;
  manufacturerId?: string;
  warehouse: string;
  quantityAvailable: number;
  quantityReserved: number;
  unit: string;
  unitPrice: number;
  status: 'IN_STOCK' | 'LOW_STOCK' | 'OUT_OF_STOCK';
  dimensions?: string;
  moq: number;
  weightKg: number;
  volumeM3: number;
  supplierName?: string;
  supplierNip?: string;
  leadTimeDays?: number;
  certifications: string[];
}

export const ENHANCED_CATALOG: EnhancedStockItem[] = [
  {
    id: '1',
    sku: 'SKU-PAL-01',
    name: 'EPAL Euro-Pallet Standard (Pine Wood)',
    category: 'Packaging & Cargo Units',
    categoryId: 'cat-pkg',
    subcategory: 'Euro Pallets & Wooden Units (EPAL, CP)',
    subcategoryId: 'cat-pkg-pallets',
    brand: 'EPAL (European Pallet Association)',
    brandId: 'b-epal',
    manufacturer: 'Drewnex Palety Sp. z o.o.',
    manufacturerId: 'm-drewnex',
    warehouse: 'Central DC Warszawa (WH-WAW-01)',
    quantityAvailable: 1850,
    quantityReserved: 100,
    unit: 'pcs',
    unitPrice: 120.0,
    status: 'IN_STOCK',
    dimensions: '1200x800x144 mm',
    moq: 20,
    weightKg: 25.0,
    volumeM3: 0.144,
    supplierName: 'Drewnex Palety Sp. z o.o.',
    supplierNip: '7822910483',
    leadTimeDays: 1,
    certifications: ['EPAL / UIC 435-2', 'ISPM 15 / IPPC (Heat Treated)'],
  },
  {
    id: '2',
    sku: 'SKU-STR-05',
    name: 'Industrial Stretch Film 23mic (Roll 300m)',
    category: 'Packaging Supplies',
    categoryId: 'cat-supplies',
    subcategory: 'Industrial Stretch Film & Wrap',
    subcategoryId: 'cat-supplies-film',
    brand: 'PlastChem Industrial',
    brandId: 'b-plastchem',
    manufacturer: 'PlastChem Poly-Works Sp. k.',
    manufacturerId: 'm-plastchem',
    warehouse: 'Central DC Warszawa (WH-WAW-01)',
    quantityAvailable: 420,
    quantityReserved: 40,
    unit: 'rolls',
    unitPrice: 411.25,
    status: 'IN_STOCK',
    dimensions: '500x120 mm',
    moq: 5,
    weightKg: 3.2,
    volumeM3: 0.015,
    supplierName: 'PlastChem Industrial Sp. k.',
    supplierNip: '8942019485',
    leadTimeDays: 2,
    certifications: ['ISO 9001:2015', 'RoHS Compliant'],
  },
  {
    id: '3',
    sku: 'SKU-HYD-02',
    name: 'Hydraulic Hand Pallet Truck 2.5t (Tandem PU)',
    category: 'Material Handling Equipment',
    categoryId: 'cat-mhe',
    subcategory: 'Hydraulic & Electric Pallet Trucks',
    subcategoryId: 'cat-mhe-pallet-trucks',
    brand: 'Jungheinrich AG',
    brandId: 'b-jungheinrich',
    manufacturer: 'Jungheinrich Manufacturing N.V.',
    manufacturerId: 'm-jungheinrich-de',
    warehouse: 'Port Logistics Hub Szczecin (WH-SZC-02)',
    quantityAvailable: 18,
    quantityReserved: 10,
    unit: 'units',
    unitPrice: 1420.05,
    status: 'LOW_STOCK',
    dimensions: '1540x540x1230 mm',
    moq: 1,
    weightKg: 78.0,
    volumeM3: 0.45,
    supplierName: 'Baltic Heavy Freight & Tools',
    supplierNip: '8522619472',
    leadTimeDays: 3,
    certifications: ['CE Marking', 'EN 1757-2 Safety Directive'],
  },
  {
    id: '4',
    sku: 'SKU-COL-09',
    name: 'Insulated Thermobox 60L Pharma/Food Grade',
    category: 'Cold Chain Equipment',
    categoryId: 'cat-cold',
    subcategory: 'Insulated Thermoboxes & Shippers',
    subcategoryId: 'cat-cold-thermoboxes',
    brand: 'Thermax Cold Chain Tech',
    brandId: 'b-thermax',
    manufacturer: 'ThermaSafe Solutions S.A.',
    manufacturerId: 'm-thermasafe',
    warehouse: 'Central DC Warszawa (WH-WAW-01)',
    quantityAvailable: 850,
    quantityReserved: 300,
    unit: 'boxes',
    unitPrice: 224.33,
    status: 'IN_STOCK',
    dimensions: '600x400x380 mm',
    moq: 10,
    weightKg: 4.8,
    volumeM3: 0.08,
    supplierName: 'Pomerania Foods & Pharma Packaging',
    supplierNip: '5832918471',
    leadTimeDays: 1,
    certifications: ['HACCP Compliant', 'GDP Pharma Transport Certified'],
  },
];

// ---- Supplier per SKU shown on the product card (moved from routes/buyer/catalog.$sku.tsx) ----
export const DEMO_SUPPLIERS: Record<string, { name: string; nip: string; moq: number }> = {
    'SKU-PAL-01': { name: 'Drewnex Palety Sp. z o.o.', nip: '7822910483', moq: 20 },
    'SKU-STR-05': { name: 'PlastChem Industrial Sp. k.', nip: '8942019485', moq: 5 },
    'SKU-HYD-02': { name: 'Baltic Heavy Freight & Tools', nip: '8522619472', moq: 1 },
    'SKU-COL-09': { name: 'Pomerania Foods & Pharma Packaging', nip: '5832918471', moq: 10 },
};

export const categoriesFixtures = createFixtureCollection<CategoryNode>(() => INITIAL_CATEGORIES);
export const brandsFixtures = createFixtureCollection<Brand>(() => INITIAL_BRANDS);
export const manufacturersFixtures = createFixtureCollection<Manufacturer>(() => INITIAL_MANUFACTURERS);
export const inventoryFixtures = createFixtureCollection<StockItem>(() => INITIAL_STOCK);
