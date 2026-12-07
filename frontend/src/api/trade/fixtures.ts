import { createFixtureCollection } from '@/api/fixture-store';

import type {
  CounterpartyPriceView,
  CounterpartySummary,
  CounterpartyView,
  PriceListView,
  RegistryLookupView,
} from './types';

// Demo data of the direct sales and purchases screens. Every object carries ALL keys of the backend record it
// mirrors (`CounterpartyDtos`, `RegistryDtos`, `TradePriceDtos`, `CounterpartySummaryDtos`): see
// `trade-fixtures.test.tsx`, which compares them to the record component names.

const AT = '2026-11-02T08:15:00Z';

const counterparty = (
  id: string,
  name: string,
  nip: string | null,
  city: string,
  role: { isCustomer: boolean; isSupplier: boolean },
  extra: Partial<CounterpartyView> = {}
): CounterpartyView => ({
  id,
  name,
  shortName: null,
  nip,
  regon: null,
  krs: null,
  street: 'ul. Przemysłowa 12',
  postalCode: '00-001',
  city,
  country: 'PL',
  email: null,
  phone: null,
  ...role,
  paymentTermDays: 14,
  discountPct: null,
  priceListId: null,
  note: null,
  status: 'ACTIVE',
  vatStatus: null,
  registryCheckedAt: null,
  platformCompanyName: null,
  createdAt: AT,
  updatedAt: AT,
  ...extra,
});

export const PRICE_LIST_HURT = 'pl-hurt';
export const PRICE_LIST_PROMO = 'pl-promo';

export const counterpartyFixtures = createFixtureCollection<CounterpartyView>(() => [
  counterparty(
    'cp-nowak',
    'Hurtownia Bracia Nowak Sp. z o.o.',
    '5260250274',
    'Warszawa',
    { isCustomer: true, isSupplier: false },
    {
      shortName: 'Bracia Nowak',
      regon: '012345678',
      krs: '0000123456',
      email: 'zamowienia@nowak-hurt.example',
      phone: '+48 22 555 01 01',
      paymentTermDays: 30,
      discountPct: 3,
      priceListId: PRICE_LIST_HURT,
      vatStatus: 'Czynny',
      registryCheckedAt: AT,
    }
  ),
  counterparty(
    'cp-elektro',
    'Elektro-Hurt Kraków S.A.',
    '5250001233',
    'Kraków',
    { isCustomer: true, isSupplier: false },
    { paymentTermDays: 14, vatStatus: 'Czynny', registryCheckedAt: AT }
  ),
  counterparty(
    'cp-stretch',
    'Stretch-Pol sp. z o.o.',
    '6340002018',
    'Katowice',
    { isCustomer: false, isSupplier: true },
    { paymentTermDays: 21, note: 'Folia i taśmy, dostawy we wtorki.' }
  ),
  counterparty(
    'cp-chemia',
    'Chemia-Prod sp. z o.o.',
    '8987654320',
    'Wrocław',
    { isCustomer: true, isSupplier: true },
    { paymentTermDays: 30, platformCompanyName: 'Chemia-Prod' }
  ),
  counterparty(
    'cp-old',
    'Skład Budowlany Mazur (zamknięty)',
    null,
    'Łódź',
    { isCustomer: true, isSupplier: false },
    { status: 'ARCHIVED' }
  ),
]);

/** Registry answers of the demo (MOCK mode of the backend). The NIP is the key. */
export const REGISTRY_UNAVAILABLE_NIP = '1112223332';
export const REGISTRY_INACTIVE_NIP = '1234567854';

const found = (
  name: string,
  city: string,
  regon: string,
  krs: string | null,
  extra: Partial<RegistryLookupView> = {}
): RegistryLookupView => ({
  result: 'FOUND',
  warning: null,
  mode: 'MOCK',
  name,
  street: 'ul. Targowa 8',
  postalCode: '03-728',
  city,
  regon,
  krs,
  vatStatus: 'Czynny',
  alreadyInDirectory: false,
  existingCounterpartyId: null,
  ...extra,
});

export const REGISTRY_FIXTURES: Record<string, RegistryLookupView> = {
  '5260250274': found('HURTOWNIA BRACIA NOWAK SPÓŁKA Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ', 'Warszawa', '012345678', '0000123456'),
  '5250001233': found('ELEKTRO-HURT KRAKÓW SPÓŁKA AKCYJNA', 'Kraków', '123456785', '0000234567'),
  '6340002018': found('STRETCH-POL SPÓŁKA Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ', 'Katowice', '234567890', '0000345678'),
  '8987654320': found('CHEMIA-PROD SPÓŁKA Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ', 'Wrocław', '345678901', '0000456789'),
  [REGISTRY_INACTIVE_NIP]: found('PHU ZEFIR JAN KOWALCZYK', 'Gdańsk', '456789012', null, {
    warning: 'ENTITY_INACTIVE',
  }),
  [REGISTRY_UNAVAILABLE_NIP]: {
    result: 'UNAVAILABLE',
    warning: 'REGISTRY_UNAVAILABLE',
    mode: null,
    name: null,
    street: null,
    postalCode: null,
    city: null,
    regon: null,
    krs: null,
    vatStatus: null,
    alreadyInDirectory: false,
    existingCounterpartyId: null,
  },
};

export const priceListFixtures = createFixtureCollection<PriceListView>(() => [
  {
    id: PRICE_LIST_HURT,
    name: 'Hurt 2026',
    validFrom: '2026-01-01',
    validTo: null,
    active: true,
    items: [
      { productId: 'prd-folia', sku: 'FOL-STR-23', name: 'Folia stretch 23 µm, 500 mm, 2,4 kg', minQty: 1, netPrice: 17.5 },
      { productId: 'prd-folia', sku: 'FOL-STR-23', name: 'Folia stretch 23 µm, 500 mm, 2,4 kg', minQty: 100, netPrice: 16.2 },
      { productId: 'prd-tasma', sku: 'TASMA-48', name: 'Taśma pakowa 48 mm × 66 m, brązowa', minQty: 1, netPrice: 2.4 },
    ],
  },
  {
    id: PRICE_LIST_PROMO,
    name: 'Promocja zimowa',
    validFrom: '2026-12-01',
    validTo: '2027-01-31',
    active: true,
    items: [
      { productId: 'prd-karton', sku: 'KART-600', name: 'Karton klapowy 600×400×400 mm, 5-warstwowy', minQty: 1, netPrice: 4.9 },
    ],
  },
  {
    id: 'pl-old',
    name: 'Cennik 2025',
    validFrom: '2025-01-01',
    validTo: '2025-12-31',
    active: false,
    items: [],
  },
]);

/** Individual prices of a counterparty (the whole set is replaced on save). */
export interface CounterpartyPricesRow {
  counterpartyId: string;
  prices: CounterpartyPriceView[];
}

export const counterpartyPriceFixtures = createFixtureCollection<CounterpartyPricesRow>(() => [
  {
    counterpartyId: 'cp-nowak',
    prices: [
      {
        productId: 'prd-folia',
        sku: 'FOL-STR-23',
        name: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
        minQty: 1,
        netPrice: 15.9,
        validFrom: '2026-11-01',
        validTo: null,
      },
    ],
  },
]);

/** Card summary per counterparty; counterparties without a row get an empty one. */
export const counterpartySummaryFixtures = createFixtureCollection<CounterpartySummary>(() => [
  {
    counterpartyId: 'cp-nowak',
    openSalesOrders: 2,
    openPurchaseOrders: 0,
    turnoverNet12m: 48210.5,
    lastDocuments: [
      { id: 'WZ/SZC1/2026/11/0014', number: 'WZ/SZC1/2026/11/0014', type: 'WZ', status: 'POSTED', docDate: '2026-11-18' },
    ],
    lastOrders: [
      { id: 'so-1', number: 'ZS/2026/11/0003', kind: 'SALES', status: 'CONFIRMED', orderDate: '2026-11-16' },
      { id: 'so-2', number: 'ZS/2026/11/0001', kind: 'SALES', status: 'CLOSED', orderDate: '2026-11-04' },
    ],
  },
]);
