import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { brandsFixtures, categoriesFixtures, inventoryFixtures, manufacturersFixtures } from './fixtures';
import type {
    Brand,
    CategoryNode,
    CreateBrandPayload,
    CreateCategoryPayload,
    CreateManufacturerPayload,
    InventoryDataSource,
    Manufacturer,
    ProductCatalogRecord,
    StockItem,
} from './types';

const slugify = (value: string) => value.toLowerCase().replace(/[^a-z0-9]/g, '-');
const codify = (value: string) => value.toUpperCase().replace(/[^A-Z0-9]/g, '-');

// ---------- Categories ----------

export function useCategoriesQuery() {
    const tenant = useTenantId();
    return useQuery<CategoryNode[]>({
        queryKey: queryKeys.catalog.categories(tenant),
        queryFn: async () =>
            fixturesEnabled()
                ? fixtureResponse(() => categoriesFixtures.all())
                : http<CategoryNode[]>('/api/v1/inventory/categories'),
        staleTime: 60 * 1000,
    });
}

export function useCreateCategoryMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (payload: CreateCategoryPayload): Promise<CategoryNode> => {
            if (!fixturesEnabled()) {
                return http<CategoryNode>('/api/v1/inventory/categories', { method: 'POST', body: payload });
            }
            return fixtureResponse(() => {
                const created: CategoryNode = {
                    id: fixtureId('cat'),
                    name: payload.name,
                    slug: payload.slug ?? slugify(payload.name),
                    description: payload.description,
                    parentId: payload.parentId,
                    isActive: true,
                    children: [],
                };
                if (payload.parentId) {
                    categoriesFixtures.update(
                        (parent) => parent.id === payload.parentId,
                        (parent) => ({ ...parent, children: [...(parent.children ?? []), created] }),
                    );
                } else {
                    categoriesFixtures.set([...categoriesFixtures.all(), created]);
                }
                return created;
            });
        },
        onSuccess: async (created) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.catalog.categories(tenant) });
            toast.success(`Категория "${created.name}" успешно добавлена!`);
        },
    });
}

// ---------- Brands ----------

export function useBrandsQuery() {
    const tenant = useTenantId();
    return useQuery<Brand[]>({
        queryKey: queryKeys.catalog.brands(tenant),
        queryFn: async () =>
            fixturesEnabled() ? fixtureResponse(() => brandsFixtures.all()) : http<Brand[]>('/api/v1/inventory/brands'),
        staleTime: 60 * 1000,
    });
}

export function useCreateBrandMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (payload: CreateBrandPayload): Promise<Brand> => {
            if (!fixturesEnabled()) return http<Brand>('/api/v1/inventory/brands', { method: 'POST', body: payload });
            return fixtureResponse(() =>
                brandsFixtures.upsert(
                    {
                        id: fixtureId('b'),
                        code: payload.code ?? codify(payload.name),
                        name: payload.name,
                        description: payload.description,
                        website: payload.website,
                        isActive: true,
                        createdAt: new Date().toISOString(),
                    },
                    (b) => b.id,
                ),
            );
        },
        onSuccess: async (created) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.catalog.brands(tenant) });
            toast.success(`Бренд "${created.name}" успешно добавлен!`);
        },
    });
}

// ---------- Manufacturers ----------

export function useManufacturersQuery() {
    const tenant = useTenantId();
    return useQuery<Manufacturer[]>({
        queryKey: queryKeys.catalog.manufacturers(tenant),
        queryFn: async () =>
            fixturesEnabled()
                ? fixtureResponse(() => manufacturersFixtures.all())
                : http<Manufacturer[]>('/api/v1/inventory/manufacturers'),
        staleTime: 60 * 1000,
    });
}

export function useCreateManufacturerMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (payload: CreateManufacturerPayload): Promise<Manufacturer> => {
            if (!fixturesEnabled()) {
                return http<Manufacturer>('/api/v1/inventory/manufacturers', { method: 'POST', body: payload });
            }
            return fixtureResponse(() =>
                manufacturersFixtures.upsert(
                    {
                        id: fixtureId('m'),
                        code: payload.code ?? codify(payload.name),
                        name: payload.name,
                        country: payload.country,
                        website: payload.website,
                        contactEmail: payload.contactEmail,
                        isActive: true,
                        createdAt: new Date().toISOString(),
                    },
                    (m) => m.id,
                ),
            );
        },
        onSuccess: async (created) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.catalog.manufacturers(tenant) });
            toast.success(`Изготовитель "${created.name}" успешно добавлен!`);
        },
    });
}

// ---------- Inventory (products × stock) ----------

function productToStockItem(product: ProductCatalogRecord, stock?: StockItem): StockItem {
    const available = stock?.quantityAvailable ?? Number(product.totalAvailable ?? 0);
    const unit = String(product.unit ?? stock?.unit ?? 'pcs').toLowerCase();
    const normalizedUnit =
        ({ pce: 'pcs', piece: 'pcs', pieces: 'pcs', box: 'boxes', roll: 'rolls' } as Record<string, string>)[unit] ?? unit;
    return {
        id: String(product.id || stock?.id || product.sku),
        sku: product.sku,
        name: product.name || stock?.name || product.sku,
        category: product.categoryName || stock?.category || '—',
        categoryId: product.categoryId || stock?.categoryId,
        brand: product.brand || stock?.brand,
        brandId: product.brandId || stock?.brandId,
        manufacturer: product.manufacturer || stock?.manufacturer,
        manufacturerId: product.manufacturerId || stock?.manufacturerId,
        warehouse: stock?.warehouse || '—',
        warehouseId: stock?.warehouseId,
        quantityAvailable: available,
        quantityReserved: stock?.quantityReserved ?? Number(product.totalReserved ?? 0),
        unit: normalizedUnit,
        unitPrice: Number(product.unitPrice ?? stock?.unitPrice ?? 0),
        status: (stock?.status ||
            (available <= 0
                ? 'OUT_OF_STOCK'
                : available <= Number(product.reorderPoint ?? 0)
                  ? 'LOW_STOCK'
                  : 'IN_STOCK')) as StockItem['status'],
        dimensions: product.dimensions || stock?.dimensions,
        weightKg: Number(product.weightKg ?? stock?.weightKg ?? 0) || undefined,
        minOrderQuantity: product.minOrderQuantity,
    };
}

async function fetchLiveInventory(): Promise<StockItem[]> {
    const [stockItems, products] = await Promise.all([
        http<StockItem[]>('/api/v1/inventory/items'),
        http<ProductCatalogRecord[]>('/api/v1/inventory/products'),
    ]);
    const stockBySku = new Map((stockItems ?? []).map((item) => [item.sku, item]));
    const merged = new Map<string, StockItem>();
    for (const product of products ?? []) merged.set(product.sku, productToStockItem(product, stockBySku.get(product.sku)));
    for (const item of stockItems ?? []) if (!merged.has(item.sku)) merged.set(item.sku, item);
    return [...merged.values()];
}

export function useInventoryQuery() {
    const tenant = useTenantId();
    return useQuery<StockItem[]>({
        queryKey: queryKeys.catalog.inventory(tenant),
        queryFn: async () => (fixturesEnabled() ? fixtureResponse(() => inventoryFixtures.all()) : fetchLiveInventory()),
        staleTime: 60 * 1000,
    });
}

export type { InventoryDataSource } from './types';

/** Where catalog data comes from: the global fixtures switch, not a per-request fallback. */
export function useInventoryDataSourceQuery() {
    const tenant = useTenantId();
    const source: InventoryDataSource = fixturesEnabled() ? 'demo' : 'live';
    return useQuery<InventoryDataSource>({
        queryKey: [...queryKeys.catalog.inventorySource(tenant), source],
        queryFn: async () => source,
        initialData: source,
        staleTime: Infinity,
    });
}

export function useCreateProductMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (newItem: StockItem): Promise<StockItem> => {
            if (!fixturesEnabled()) {
                const created = await http<ProductCatalogRecord>('/api/v1/inventory/products', {
                    method: 'POST',
                    body: newItem,
                });
                return productToStockItem({ ...newItem, ...created });
            }
            return fixtureResponse(() => inventoryFixtures.upsert(newItem, (i) => i.sku));
        },
        onSuccess: async (created) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.catalog.inventory(tenant) });
            toast.success(`Товар ${created.sku} (${created.name}) успешно добавлен в каталог и на склад!`);
        },
    });
}
