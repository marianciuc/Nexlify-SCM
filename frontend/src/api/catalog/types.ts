export type { Brand, CategoryNode, Manufacturer, StockItem } from '@/types/scm-domain';

export interface CreateCategoryPayload {
    name: string;
    slug?: string;
    description?: string;
    parentId?: string | null;
    sortOrder?: number;
}

export interface CreateBrandPayload {
    name: string;
    code?: string;
    description?: string;
    website?: string;
}

export interface CreateManufacturerPayload {
    name: string;
    code?: string;
    country?: string;
    website?: string;
    contactEmail?: string;
}

export interface ProductQueryParams {
    search?: string;
    categoryId?: string;
    brandId?: string;
    manufacturerId?: string;
}

export interface ProductCatalogRecord {
    id: string;
    sku: string;
    name: string;
    description?: string;
    categoryId?: string;
    categoryName?: string;
    unit?: string;
    unitPrice?: number | string;
    currency?: string;
    weightKg?: number | string;
    dimensions?: string;
    manufacturer?: string;
    brand?: string;
    brandId?: string;
    manufacturerId?: string;
    minOrderQuantity?: number;
    reorderPoint?: number;
    totalAvailable?: number;
    totalReserved?: number;
    isActive?: boolean;
}

export type InventoryDataSource = 'live' | 'demo';
