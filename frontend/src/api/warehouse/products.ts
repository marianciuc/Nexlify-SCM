import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';

import { createFixtureCollection, fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { catalogCategoryOptions } from '@/api/platform/fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { batchFixtures } from './batches';
import { stockFixtures } from './fixtures';

// ================================================================ Towary (SCR-320 / SCR-321)
// Company-owned products: the warehouse's own item cards, no marketplace offer needed.
// `/api/v1/inventory/products` (ProductController, UnitController, ProductMovementsController, ProductPublishController).

export type ProductStatus = 'ACTIVE' | 'ARCHIVED';
export type BatchPolicy = 'FEFO' | 'FIFO' | 'LIFO';
export const BATCH_POLICIES: BatchPolicy[] = ['FEFO', 'FIFO', 'LIFO'];
export const VAT_RATES = ['23', '8', '5', '0', 'ZW'] as const;

export interface ProductView {
  id: string;
  sku: string;
  name: string;
  gtin: string | null;
  groupName: string | null;
  brand: string | null;
  categoryId: string | null;
  /** Code of the base unit (`szt`). */
  baseUnit: string;
  /** Label of the base unit (`szt.`). */
  baseUnitLabel: string;
  vatRate: string;
  batchPolicy: BatchPolicy;
  minShelfDays: number;
  weightKg: number | null;
  grossWeightKg: number | null;
  dimensionsMm: string | null;
  status: ProductStatus;
  unitCost: number | null;
  /** An offer row with this id exists and is not archived. */
  published: boolean;
  offerStatus: string | null;
  /**
   * Base net sale price (PLN, 4 decimals); `null` = none set. The key is ABSENT for a role without trade prices
   * (a warehouse operator): screens render nothing for it, not a dash.
   */
  salePriceNet?: number | null;
}

export interface ProductInput {
  /** Present when editing. */
  id?: string;
  sku: string;
  name: string;
  gtin?: string | null;
  groupName?: string | null;
  brand?: string | null;
  categoryId?: string | null;
  baseUnit?: string;
  vatRate?: string;
  batchPolicy?: BatchPolicy;
  minShelfDays?: number | null;
  weightKg?: number | null;
  grossWeightKg?: number | null;
  dimensionsMm?: string | null;
  /**
   * Base net sale price. Leaving it out KEEPS the stored price; the price is removed only with `clearSalePrice`
   * (sending both is a 422). A role without `trade.price.view` sends neither.
   */
  salePriceNet?: number | null;
  clearSalePrice?: boolean;
}

export interface UnitView {
  code: string;
  label: string;
}

export interface ProductUnitView {
  unitCode: string;
  label: string;
  /** How many base units one of this unit holds (>= 2). */
  factor: number;
  gtin: string | null;
}

export interface ProductUnitInput {
  unitCode: string;
  factor: number;
  gtin?: string | null;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ProductMovementRow {
  /** ISO instant. */
  at: string;
  kind: 'RECEIPT' | 'ISSUE' | 'TRANSFER' | 'RELOCATE' | 'STOCKTAKE' | 'CORRECTION';
  documentNumber: string;
  documentType: string;
  warehouseCode: string;
  batchNo: string | null;
  quantity: number;
  orderNumber: string | null;
  /** User id that posted the document (null for a relocation or a document posted by the system). */
  actor: string | null;
  /** Counterparty of the document that booked the movement, and the number of its sales / purchase order. */
  counterpartyId?: string | null;
  counterpartyName?: string | null;
  tradeOrderNumber?: string | null;
}

export interface ProductsQuery {
  q?: string;
  /** Empty = every status. */
  status?: ProductStatus | '';
  /** 0-based. */
  page?: number;
  size?: number;
}

export interface PublishProductInput {
  productId: string;
  netPrice: string;
  moq?: number | null;
  multiple?: number | null;
  leadTimeDays?: number | null;
}

export interface PublishResult {
  outcome: string;
  proposalId: string | null;
  offerId: string | null;
  receiptDraft: string | null;
}

/** What a product still lacks before it can go on the marketplace (ProductPublishService answers 400 without them). */
export function publishBlockers(
  p: Pick<ProductView, 'gtin' | 'categoryId'>
): Array<'gtin' | 'category'> {
  return [
    ...(p.gtin?.trim() ? [] : (['gtin'] as const)),
    ...(p.categoryId?.trim() ? [] : (['category'] as const)),
  ];
}

/** GTIN-8/12/13/14 check digit (GS1 mod 10). */
export function isValidGtin(raw: string): boolean {
  const gtin = raw.trim();
  if (!/^\d+$/.test(gtin) || ![8, 12, 13, 14].includes(gtin.length)) return false;
  const digits = [...gtin].map(Number);
  const check = digits.pop()!;
  const sum = digits.reverse().reduce((s, d, i) => s + d * (i % 2 === 0 ? 3 : 1), 0);
  return (10 - (sum % 10)) % 10 === check;
}

/** The base quantity of `quantity` of a unit: `3 karton × 12 = 36`. */
export const toBaseQuantity = (quantity: number, factor: number) => quantity * factor;

// ---------------------------------------------------------------- fixtures

const product = (
  id: string,
  sku: string,
  name: string,
  gtin: string | null,
  weightKg: number,
  unitCost: number,
  baseUnit: 'szt' | 'opak',
  published: boolean,
  categoryId: string | null = null
): ProductView => ({
  id,
  sku,
  name,
  gtin,
  // The backend keeps text columns as '' (never null) and answers minShelfDays 7 when none was sent.
  groupName: '',
  brand: '',
  categoryId,
  baseUnit,
  baseUnitLabel: baseUnit === 'szt' ? 'szt.' : 'op.',
  vatRate: '23',
  batchPolicy: 'FEFO',
  minShelfDays: 7,
  weightKg,
  grossWeightKg: null,
  dimensionsMm: '',
  status: 'ACTIVE',
  unitCost,
  published,
  offerStatus: published ? 'ACTIVE' : null,
});

const INITIAL_PRODUCTS: ProductView[] = [
  product(
    'prd-folia',
    'FOL-STR-23',
    'Folia stretch 23 µm, 500 mm, 2,4 kg',
    '5901234123457',
    2.4,
    12.4,
    'szt',
    true,
    'cat-pack-film'
  ),
  product(
    'prd-tasma',
    'TASMA-48',
    'Taśma pakowa 48 mm × 66 m, brązowa',
    '5901234567012',
    0.2,
    1.55,
    'szt',
    true,
    'cat-pack-tape'
  ),
  product(
    'prd-karton',
    'KART-600',
    'Karton klapowy 600×400×400 mm, 5-warstwowy',
    '5901234890011',
    0.9,
    3.1,
    'szt',
    false
  ),
  product(
    'prd-chempol',
    'CHEM-PRO-5',
    'Środek czyszczący ChemPol Pro 5 l',
    '5907771234561',
    5.3,
    29.4,
    'szt',
    false,
    'cat-chem-clean'
  ),
  product(
    'prd-rekawice',
    'REK-NIT-M',
    'Rękawice nitrylowe M, 100 szt.',
    null,
    0.6,
    16.2,
    'opak',
    false,
    'cat-bhp-gloves'
  ),
];

const SEED_SALE_PRICES: Record<string, number> = { 'prd-folia': 17.5, 'prd-tasma': 2.4, 'prd-karton': 4.9 };

export const productFixtures = createFixtureCollection<ProductView>(() =>
  INITIAL_PRODUCTS.map(p => ({ ...p, salePriceNet: SEED_SALE_PRICES[p.id] ?? null }))
);

export const UNIT_FIXTURES: UnitView[] = [
  { code: 'szt', label: 'szt.' },
  { code: 'kg', label: 'kg' },
  { code: 'g', label: 'g' },
  { code: 'l', label: 'l' },
  { code: 'ml', label: 'ml' },
  { code: 'm', label: 'm' },
  { code: 'm2', label: 'm²' },
  { code: 'opak', label: 'op.' },
  { code: 'karton', label: 'karton' },
  { code: 'paleta', label: 'paleta' },
  { code: 'kpl', label: 'kpl.' },
];

interface ProductUnitsRow {
  productId: string;
  units: ProductUnitView[];
}

const productUnitFixtures = createFixtureCollection<ProductUnitsRow>(() => [
  {
    productId: 'prd-folia',
    units: [
      { unitCode: 'karton', label: 'karton', factor: 12, gtin: null },
      { unitCode: 'paleta', label: 'paleta', factor: 480, gtin: null },
    ],
  },
  {
    productId: 'prd-tasma',
    units: [{ unitCode: 'karton', label: 'karton', factor: 36, gtin: null }],
  },
]);

const reject = (
  status: number,
  code: string,
  detail: string,
  fields: Record<string, string> = {}
) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, message })),
  });

const norm = (value: string | null | undefined) => (value ?? '').trim();
const unitLabel = (code: string) => UNIT_FIXTURES.find(u => u.code === code)?.label ?? code;

function saveFixture(input: ProductInput): ProductView {
  const existing = input.id ? productFixtures.find(p => p.id === input.id) : undefined;
  if (input.id && !existing) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
  const sku = norm(input.sku); // the backend trims, it does not change the case
  const gtin = norm(input.gtin) || null;
  if (!sku || !norm(input.name))
    throw reject(400, 'VALIDATION_FAILED', 'sku and name are required');
  if (productFixtures.find(p => p.sku === sku && p.id !== existing?.id)) {
    throw reject(409, 'PRODUCT_SKU_EXISTS', `SKU already used: ${sku}`);
  }
  if (gtin && gtin !== existing?.gtin) {
    if (!isValidGtin(gtin))
      throw reject(422, 'GTIN_INVALID', `GTIN check digit or length is invalid: ${gtin}`, { gtin });
    if (
      productFixtures.find(p => p.gtin === gtin && p.id !== existing?.id && p.status === 'ACTIVE')
    ) {
      throw reject(409, 'PRODUCT_GTIN_EXISTS', `GTIN already used by an active product: ${gtin}`);
    }
  }
  const baseUnit = norm(input.baseUnit).toLowerCase() || 'szt';
  const shelf = input.minShelfDays ?? 7;
  if (shelf < 0) throw reject(400, 'BAD_REQUEST', 'minShelfDays must not be negative');
  const categoryId = norm(input.categoryId) || null; // PUT is a full replace: null clears the category
  if (categoryId && !catalogCategoryOptions.some(c => c.id === categoryId)) {
    throw reject(422, 'CATALOG_CATEGORY_UNKNOWN', `Unknown category: ${categoryId}`);
  }
  // Weights are NOT NULL in the backend: nothing sent is stored as 0.000.
  const weight = (value: number | null | undefined) => {
    if (value != null && value < 0) throw reject(400, 'BAD_REQUEST', 'weight must not be negative');
    return Math.round((value ?? 0) * 1000) / 1000;
  };
  // omitted keeps the stored price, `clearSalePrice` removes it, both together are refused (ProductService)
  if (input.clearSalePrice && input.salePriceNet != null) {
    throw reject(422, 'PRICE_TIER_INVALID', 'salePriceNet and clearSalePrice cannot be sent together', {
      salePriceNet: 'salePriceNet and clearSalePrice cannot be sent together',
    });
  }
  if (input.salePriceNet != null && input.salePriceNet < 0) {
    throw reject(422, 'PRICE_TIER_INVALID', 'salePriceNet must be between 0 and 99999999999.9999', {
      salePriceNet: 'salePriceNet must be between 0 and 99999999999.9999',
    });
  }
  const salePriceNet = input.clearSalePrice
    ? null
    : input.salePriceNet != null
      ? Math.round(input.salePriceNet * 10_000) / 10_000
      : (existing?.salePriceNet ?? null);
  const saved: ProductView = {
    id: existing?.id ?? fixtureId('prd'),
    sku,
    name: norm(input.name),
    gtin,
    groupName: norm(input.groupName),
    brand: norm(input.brand),
    categoryId,
    baseUnit,
    baseUnitLabel: unitLabel(baseUnit),
    vatRate: norm(input.vatRate).toUpperCase() || '23',
    batchPolicy: input.batchPolicy ?? 'FEFO',
    minShelfDays: shelf,
    weightKg: weight(input.weightKg),
    grossWeightKg: weight(input.grossWeightKg),
    dimensionsMm: norm(input.dimensionsMm),
    status: existing?.status ?? 'ACTIVE',
    unitCost: existing?.unitCost ?? null,
    published: existing?.published ?? false,
    offerStatus: existing?.offerStatus ?? null,
    salePriceNet,
  };
  return productFixtures.upsert(saved, p => p.id);
}

function searchFixture(params: ProductsQuery): PageResponse<ProductView> {
  const needle = norm(params.q).toLowerCase();
  const size = params.size ?? 20;
  const page = params.page ?? 0;
  const all = productFixtures
    .all()
    .filter(
      p =>
        (!params.status || p.status === params.status) &&
        (!needle ||
          p.name.toLowerCase().includes(needle) ||
          p.sku.toLowerCase().includes(needle) ||
          (p.gtin ?? '').includes(needle))
    )
    .sort((a, b) => a.name.localeCompare(b.name, 'pl'));
  return {
    content: all.slice(page * size, page * size + size),
    page,
    size,
    totalElements: all.length,
    totalPages: Math.max(1, Math.ceil(all.length / size)),
  };
}

const stockOnHand = (name: string) =>
  stockFixtures
    .all()
    .filter(s => s.productName === name)
    .reduce((sum, s) => sum + s.onHand, 0);

function movementsFixture(
  productId: string,
  page: number,
  size: number
): PageResponse<ProductMovementRow> {
  const found = productFixtures.find(p => p.id === productId);
  const rows = batchFixtures
    .all()
    .filter(b => found && b.productName === found.name)
    .flatMap(b =>
      b.movements.map<ProductMovementRow>(m => ({
        at: m.at,
        kind:
          m.quantity === 0
            ? 'RELOCATE'
            : m.quantity > 0
              ? 'RECEIPT'
              : m.documentType === 'MM'
                ? 'TRANSFER'
                : 'ISSUE',
        documentNumber: m.documentNo,
        documentType: m.documentType,
        warehouseCode: b.warehouseCode,
        batchNo: b.batchNo,
        quantity: m.quantity,
        orderNumber: m.orderNo ?? null,
        actor: null,
      }))
    )
    .sort((a, b) => b.at.localeCompare(a.at));
  return {
    content: rows.slice(page * size, page * size + size),
    page,
    size,
    totalElements: rows.length,
    totalPages: Math.max(1, Math.ceil(rows.length / size)),
  };
}

// ---------------------------------------------------------------- queries

const BASE = '/api/v1/inventory';

export function useProductsQuery(params: ProductsQuery = {}, options: { enabled?: boolean } = {}) {
  const tenant = useTenantId();
  const normalized = {
    q: norm(params.q),
    status: params.status ?? '',
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  return useQuery({
    enabled: options.enabled ?? true,
    queryKey: [...queryKeys.warehouse.products(tenant), 'list', normalized],
    // The previous result stays on screen while a new search runs; a late response of an older key never
    // replaces the data of the current key (the cache is keyed by the search, not by arrival order).
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<ProductView>> => {
      if (!fixturesEnabled()) {
        const search = new URLSearchParams();
        if (normalized.q) search.set('q', normalized.q);
        if (normalized.status) search.set('status', normalized.status);
        search.set('page', String(normalized.page));
        search.set('size', String(normalized.size));
        return http<PageResponse<ProductView>>(`${BASE}/products?${search}`);
      }
      return fixtureResponse(() => searchFixture(normalized));
    },
  });
}

export function useProductQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.warehouse.products(tenant), 'detail', id],
    queryFn: async (): Promise<ProductView | null> => {
      if (!fixturesEnabled())
        return http<ProductView>(`${BASE}/products/${encodeURIComponent(id!)}`);
      return fixtureResponse(() => productFixtures.find(p => p.id === id) ?? null);
    },
  });
}

export function useUnitsQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: queryKeys.warehouse.units(tenant),
    staleTime: 60 * 60 * 1000,
    queryFn: async (): Promise<UnitView[]> => {
      if (!fixturesEnabled()) return http<UnitView[]>(`${BASE}/units`);
      return fixtureResponse(UNIT_FIXTURES);
    },
  });
}

export function useProductUnitsQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.warehouse.products(tenant), 'units', id],
    queryFn: async (): Promise<ProductUnitView[]> => {
      if (!fixturesEnabled())
        return http<ProductUnitView[]>(`${BASE}/products/${encodeURIComponent(id!)}/units`);
      return fixtureResponse(() => productUnitFixtures.find(r => r.productId === id)?.units ?? []);
    },
  });
}

export function useProductMovementsQuery(id: string | null | undefined, page = 0, size = 20) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.warehouse.products(tenant), 'movements', id, page, size],
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<ProductMovementRow>> => {
      if (!fixturesEnabled()) {
        return http<PageResponse<ProductMovementRow>>(
          `${BASE}/products/${encodeURIComponent(id!)}/movements?page=${page}&size=${size}`
        );
      }
      return fixtureResponse(() => movementsFixture(id!, page, size));
    },
  });
}

// ---------------------------------------------------------------- mutations

/** What a product's text is printed on besides the product screens: stock, batches, documents, picker search. */
export function productPrintedKeys(tenant: Parameters<typeof queryKeys.warehouse.products>[0]) {
  return [
    queryKeys.warehouse.products(tenant),
    queryKeys.warehouse.stock(tenant),
    queryKeys.warehouse.batches(tenant),
    queryKeys.warehouse.documents(tenant),
    queryKeys.warehouse.stocktakes(tenant),
  ];
}

/** After a product was renamed, archived or otherwise changed: every screen that prints its name refetches. */
export function invalidateProductScreens(
  queryClient: QueryClient,
  tenant: Parameters<typeof queryKeys.warehouse.products>[0]
) {
  return Promise.all(
    productPrintedKeys(tenant).map(queryKey => queryClient.invalidateQueries({ queryKey }))
  );
}

function useInvalidateProducts() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () => invalidateProductScreens(queryClient, tenant);
}

/** Create (no `id`) or update (`id`) a company product. */
export function useSaveProductMutation() {
  const invalidate = useInvalidateProducts();
  return useMutation({
    mutationFn: async ({ id, ...body }: ProductInput): Promise<ProductView> => {
      if (!fixturesEnabled()) {
        return http<ProductView>(
          id ? `${BASE}/products/${encodeURIComponent(id)}` : `${BASE}/products`,
          {
            method: id ? 'PUT' : 'POST',
            body,
          }
        );
      }
      return fixtureResponse(() => saveFixture({ id, ...body }));
    },
    onSuccess: invalidate,
  });
}

export function useArchiveProductMutation() {
  const invalidate = useInvalidateProducts();
  return useMutation({
    mutationFn: async (id: string): Promise<ProductView> => {
      if (!fixturesEnabled()) {
        return http<ProductView>(`${BASE}/products/${encodeURIComponent(id)}/archive`, {
          method: 'POST',
        });
      }
      return fixtureResponse(() => {
        const found = productFixtures.find(p => p.id === id);
        if (!found) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
        const onHand = stockOnHand(found.name);
        if (onHand > 0)
          throw reject(409, 'PRODUCT_HAS_STOCK', `Product still has stock on hand: ${onHand}`);
        return productFixtures.update(
          p => p.id === id,
          p => ({ ...p, status: 'ARCHIVED' })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** `POST /products/{id}/restore` (admin, supervisor): an archived product is ACTIVE again; 409 PRODUCT_GTIN_EXISTS if its GTIN is taken. */
export function useRestoreProductMutation() {
  const invalidate = useInvalidateProducts();
  return useMutation({
    mutationFn: async (id: string): Promise<ProductView> => {
      if (!fixturesEnabled()) {
        return http<ProductView>(`${BASE}/products/${encodeURIComponent(id)}/restore`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const found = productFixtures.find(p => p.id === id);
        if (!found) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
        return productFixtures.update(
          p => p.id === id,
          p => ({ ...p, status: 'ACTIVE' })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** Replaces the additional units of a product (the list is the whole truth). */
export function useSaveProductUnitsMutation() {
  const invalidate = useInvalidateProducts();
  return useMutation({
    mutationFn: async ({
      productId,
      units,
    }: {
      productId: string;
      units: ProductUnitInput[];
    }): Promise<ProductUnitView[]> => {
      if (!fixturesEnabled()) {
        return http<ProductUnitView[]>(`${BASE}/products/${encodeURIComponent(productId)}/units`, {
          method: 'PUT',
          body: units,
        });
      }
      return fixtureResponse(() => {
        const found = productFixtures.find(p => p.id === productId);
        if (!found) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
        const seen = new Set<string>();
        units.forEach((u, i) => {
          if (u.unitCode === found.baseUnit || seen.has(u.unitCode)) {
            throw reject(422, 'UNIT_CONVERSION_INVALID', `Unit listed twice: ${u.unitCode}`, {
              unitCode: String(i),
            });
          }
          if (!Number.isInteger(u.factor) || u.factor < 2) {
            throw reject(422, 'UNIT_CONVERSION_INVALID', 'Factor must be at least 2', {
              factor: String(i),
            });
          }
          seen.add(u.unitCode);
        });
        const next = units.map<ProductUnitView>(u => ({
          unitCode: u.unitCode,
          label: unitLabel(u.unitCode),
          factor: u.factor,
          gtin: norm(u.gtin) || null,
        }));
        productUnitFixtures.upsert({ productId, units: next }, r => r.productId);
        return next;
      });
    },
    onSuccess: invalidate,
  });
}

/** "Wystaw na rynku": puts a company product on the marketplace (MARKET module, SELL capability). */
export function usePublishProductMutation() {
  const invalidate = useInvalidateProducts();
  return useMutation({
    mutationFn: async ({ productId, ...body }: PublishProductInput): Promise<PublishResult> => {
      if (!fixturesEnabled()) {
        return http<PublishResult>(`${BASE}/products/${encodeURIComponent(productId)}/publish`, {
          method: 'POST',
          body,
        });
      }
      return fixtureResponse(() => {
        const found = productFixtures.find(p => p.id === productId);
        if (!found) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
        // The same checks as ProductPublishService: 400 without a GTIN or a category, none for an archived product.
        if (found.status === 'ARCHIVED')
          throw reject(400, 'BAD_REQUEST', 'an archived product cannot be published');
        if (!norm(found.gtin)) throw reject(400, 'BAD_REQUEST', 'gtin is required to publish');
        if (!norm(found.categoryId))
          throw reject(400, 'BAD_REQUEST', 'categoryId is required to publish');
        productFixtures.update(
          p => p.id === productId,
          p => ({ ...p, published: true, offerStatus: 'ACTIVE' })
        );
        return {
          outcome: 'OFFER_CREATED',
          proposalId: null,
          offerId: productId,
          receiptDraft: null,
        };
      });
    },
    onSuccess: invalidate,
  });
}

/** One-off lookup for the barcode scanner: the active product with exactly this GTIN (or `null`). */
export async function findProductByGtin(code: string): Promise<ProductView | null> {
  const gtin = code.trim();
  const page = fixturesEnabled()
    ? await fixtureResponse(() => searchFixture({ q: gtin, status: 'ACTIVE', size: 5 }))
    : await http<PageResponse<ProductView>>(
        `${BASE}/products?${new URLSearchParams({ q: gtin, status: 'ACTIVE', size: '5' })}`
      );
  return page.content.find(p => p.gtin === gtin) ?? null;
}
