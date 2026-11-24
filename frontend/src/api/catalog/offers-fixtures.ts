import { createFixtureCollection } from '@/api/fixture-store';

import type { CatalogCategory, MasterProduct, OfferTier, ProductOffer, SellerSummary } from './offers-types';

// TODO(api): master catalog + offers endpoints (catalog service, note 33) are not exposed by the gateway yet.
// Figma demo set (page 01 Zakupy): ChemPol S.A., PakSerwis sp. z o.o., Folmax sp. z o.o.

const day = (offset: number) => {
  const d = new Date();
  d.setDate(d.getDate() + offset);
  return d.toISOString().slice(0, 10);
};

export const DEMO_SELLERS: Record<'chempol' | 'pakserwis' | 'folmax', SellerSummary> = {
  chempol: { id: 'seller-chempol', name: 'ChemPol S.A.', city: 'Szczecin', nip: '8512345678', score: 92, ordersCount: 418, verified: true },
  pakserwis: { id: 'seller-pakserwis', name: 'PakSerwis sp. z o.o.', city: 'Poznań', nip: '7792103345', score: 88, ordersCount: 263, verified: true },
  folmax: { id: 'seller-folmax', name: 'Folmax sp. z o.o.', city: 'Łódź', nip: '7251002211', score: 74, ordersCount: 97, verified: true },
};

export const CATALOG_CATEGORIES: CatalogCategory[] = [
  { id: 'packaging', name: 'Opakowania' },
  { id: 'chemicals', name: 'Chemia profesjonalna' },
  { id: 'safety', name: 'BHP' },
];

const tiers = (...pairs: Array<[number, string]>): OfferTier[] => pairs.map(([minQty, unitPrice]) => ({ minQty, unitPrice }));

function offer(
  masterProductId: string,
  seller: SellerSummary,
  init: Omit<ProductOffer, 'id' | 'masterProductId' | 'seller' | 'status' | 'unit'> & Partial<Pick<ProductOffer, 'status' | 'unit'>>
): ProductOffer {
  return { id: `${masterProductId}--${seller.id}`, masterProductId, seller, status: 'ACTIVE', unit: 'szt.', ...init };
}

const { chempol, pakserwis, folmax } = DEMO_SELLERS;

export function seedMasterProducts(): MasterProduct[] {
  return [
    {
      id: 'folia-stretch-23',
      name: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
      gtin: '5901234123457',
      categoryId: 'packaging',
      categoryPath: ['Opakowania', 'Folie'],
      status: 'ACTIVE',
      photos: 3,
      warehouses: 3,
      params: [
        { label: 'Grubość', value: '23 µm' },
        { label: 'Szerokość', value: '500 mm' },
        { label: 'Waga rolki', value: '2,4 kg' },
        { label: 'Opakowanie', value: '6 rolek / karton · 40 kartonów / paleta' },
      ],
      offers: [
        offer('folia-stretch-23', chempol, {
          tiers: tiers([1, '24.90'], [50, '23.40'], [200, '21.90'], [400, '17.20']),
          priceSource: 'prog',
          moq: 40,
          step: 40,
          stock: 932,
          deliveryFrom: day(2),
          weightKg: 1.06,
        }),
        offer('folia-stretch-23', folmax, {
          tiers: tiers([1, '19.90'], [40, '17.40']),
          priceSource: 'prog',
          moq: 1,
          step: 1,
          stock: 1200,
          deliveryFrom: day(3),
          weightKg: 1.06,
        }),
        offer('folia-stretch-23', pakserwis, {
          tiers: tiers([1, '17.60']),
          priceSource: 'bazowa',
          moq: 6,
          step: 6,
          stock: 300,
          deliveryFrom: day(1),
          weightKg: 1.06,
        }),
      ],
    },
    {
      id: 'tasma-pakowa-48',
      name: 'Taśma pakowa 48 mm × 66 m, brązowa',
      gtin: '5901234567012',
      categoryId: 'packaging',
      categoryPath: ['Opakowania', 'Taśmy'],
      status: 'ACTIVE',
      photos: 2,
      warehouses: 3,
      params: [
        { label: 'Szerokość', value: '48 mm' },
        { label: 'Długość', value: '66 m' },
        { label: 'Kolor', value: 'brązowy' },
        { label: 'Opakowanie', value: '36 rolek / karton' },
      ],
      offers: [
        offer('tasma-pakowa-48', pakserwis, {
          tiers: tiers([1, '2.90'], [108, '2.65'], [324, '2.50']),
          priceSource: 'prog',
          moq: 36,
          step: 36,
          stock: 5400,
          deliveryFrom: day(3),
          weightKg: 0.26,
        }),
        offer('tasma-pakowa-48', chempol, {
          tiers: tiers([1, '2.95']),
          priceSource: 'cennik',
          moq: 36,
          step: 36,
          stock: 900,
          deliveryFrom: day(2),
          weightKg: 0.26,
        }),
      ],
    },
    {
      id: 'karton-klapowy-600',
      name: 'Karton klapowy 600×400×400 mm, 5W',
      gtin: '5905513002217',
      categoryId: 'packaging',
      categoryPath: ['Opakowania', 'Kartony'],
      status: 'ACTIVE',
      photos: 1,
      warehouses: 3,
      params: [
        { label: 'Wymiary', value: '600×400×400 mm' },
        { label: 'Fala', value: '5W (BC)' },
        { label: 'Opakowanie', value: '20 szt. / paczka' },
      ],
      offers: [
        offer('karton-klapowy-600', pakserwis, {
          tiers: tiers([1, '5.40'], [200, '4.85']),
          priceSource: 'prog',
          moq: 20,
          step: 20,
          stock: 2600,
          deliveryFrom: day(3),
          weightKg: 0.9,
        }),
      ],
    },
    {
      id: 'paleta-eur-epal',
      name: 'Paleta EUR EPAL 1200×800',
      gtin: '5900000120086',
      categoryId: 'packaging',
      categoryPath: ['Opakowania', 'Palety'],
      status: 'ACTIVE',
      photos: 2,
      warehouses: 1,
      params: [
        { label: 'Wymiary', value: '1200×800×144 mm' },
        { label: 'Nośność', value: '1500 kg' },
        { label: 'Materiał', value: 'drewno sosnowe' },
      ],
      offers: [
        offer('paleta-eur-epal', folmax, {
          tiers: tiers([1, '68.00'], [30, '62.00']),
          priceSource: 'prog',
          moq: 10,
          step: 10,
          stock: 420,
          deliveryFrom: day(4),
          weightKg: 25,
        }),
      ],
    },
    {
      id: 'rekawice-nitrylowe-m',
      name: 'Rękawice nitrylowe M, 100 szt.',
      gtin: '5906660102231',
      categoryId: 'safety',
      categoryPath: ['BHP', 'Rękawice'],
      status: 'ACTIVE',
      photos: 1,
      warehouses: 3,
      params: [
        { label: 'Rozmiar', value: 'M' },
        { label: 'Materiał', value: 'nitryl, bezpudrowe' },
        { label: 'Opakowanie', value: '100 szt. / pudełko · 10 pudełek / karton' },
      ],
      offers: [
        offer('rekawice-nitrylowe-m', chempol, {
          tiers: tiers([1, '23.90'], [50, '21.40']),
          priceSource: 'cennik',
          moq: 10,
          step: 10,
          stock: 640,
          deliveryFrom: day(2),
          weightKg: 0.55,
        }),
      ],
    },
    {
      id: 'srodek-chempol-pro-5l',
      name: 'Środek czyszczący ChemPol Pro 5 l',
      gtin: '5907712000418',
      categoryId: 'chemicals',
      categoryPath: ['Chemia profesjonalna', 'Środki czyszczące'],
      status: 'PROVISIONAL',
      photos: 1,
      warehouses: 3,
      params: [
        { label: 'Pojemność', value: '5 l' },
        { label: 'pH', value: '11,5' },
        { label: 'Opakowanie', value: '4 kanistry / karton · 30 kartonów / paleta' },
      ],
      offers: [
        offer('srodek-chempol-pro-5l', chempol, {
          tiers: tiers([1, '38.50']),
          priceSource: 'bazowa',
          moq: 12,
          step: 12,
          stock: 480,
          deliveryFrom: day(2),
          weightKg: 5.4,
        }),
      ],
    },
    {
      id: 'odtluszczacz-chempol-pro-10l',
      name: 'ChemPol Odtłuszczacz przemysłowy Pro 10 l',
      gtin: '5907712000531',
      categoryId: 'chemicals',
      categoryPath: ['Chemia profesjonalna', 'Odtłuszczacze'],
      status: 'ACTIVE',
      photos: 1,
      warehouses: 2,
      params: [
        { label: 'Pojemność', value: '10 l' },
        { label: 'Opakowanie', value: '2 kanistry / karton' },
      ],
      offers: [
        offer('odtluszczacz-chempol-pro-10l', chempol, {
          tiers: tiers([1, '71.00'], [24, '66.50']),
          priceSource: 'prog',
          moq: 2,
          step: 2,
          stock: 150,
          deliveryFrom: day(2),
          weightKg: 10.8,
        }),
      ],
    },
    {
      // S2 "Produkt został scalony" — the old URL lands on the reference card (301).
      id: 'odtluszczacz-pro-10',
      name: 'Odtłuszczacz Pro 10 l (ChemPol)',
      gtin: '5907712000530',
      categoryId: 'chemicals',
      categoryPath: ['Chemia profesjonalna', 'Odtłuszczacze'],
      status: 'MERGED',
      mergedIntoId: 'odtluszczacz-chempol-pro-10l',
      photos: 0,
      warehouses: 0,
      params: [],
      offers: [],
    },
    {
      // E "Brak ofert dla tego produktu".
      id: 'folia-babelkowa-100',
      name: 'Folia bąbelkowa 1 m × 100 m',
      gtin: '5901234999012',
      categoryId: 'packaging',
      categoryPath: ['Opakowania', 'Folie'],
      status: 'ACTIVE',
      photos: 1,
      warehouses: 0,
      params: [
        { label: 'Szerokość', value: '1 m' },
        { label: 'Długość', value: '100 m' },
      ],
      offers: [],
    },
  ];
}

export const masterProductsFixtures = createFixtureCollection<MasterProduct>(seedMasterProducts);
