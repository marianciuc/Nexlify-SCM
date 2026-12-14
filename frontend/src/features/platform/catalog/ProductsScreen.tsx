import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, ListFilter, Package, Pencil } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { productLifecycle, useMasterProductsQuery } from '@/api/platform/catalog-admin-queries';
import type { MasterProductAdmin, ProductLifecycle } from '@/api/platform/catalog-admin-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { formatDate, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

import { ProductLifecycleChip } from './common';

/** URL state of SCR-706. */
export interface ProductsSearch {
  q?: string;
  category?: string;
  status?: ProductLifecycle;
  /** Only master cards without any offer. */
  noOffers?: 'yes';
  view?: 'attention';
  scenario?: string;
}

export const PRODUCT_LIFECYCLES: ProductLifecycle[] = ['ACTIVE', 'PHASING_OUT', 'DISCONTINUED', 'PROVISIONAL', 'MERGED'];

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseProductsSearch = (s: Record<string, unknown>): ProductsSearch => ({
  q: str(s.q),
  category: str(s.category),
  status: PRODUCT_LIFECYCLES.includes(s.status as ProductLifecycle) ? (s.status as ProductLifecycle) : undefined,
  noOffers: s.noOffers === 'yes' ? 'yes' : undefined,
  view: s.view === 'attention' ? 'attention' : undefined,
  scenario: str(s.scenario),
});

export function filterProducts(products: MasterProductAdmin[], search: ProductsSearch): MasterProductAdmin[] {
  const q = search.q?.trim().toLowerCase();
  return products.filter((p) => {
    if (q && ![p.name, p.gtin, p.brand].some((v) => v.toLowerCase().includes(q))) return false;
    if (search.category && p.categoryName !== search.category) return false;
    if (search.status && productLifecycle(p) !== search.status) return false;
    if (search.noOffers && p.offers > 0) return false;
    // "Wymaga uwagi": provisional cards and live offers on a withdrawn card.
    if (search.view === 'attention' && !(p.status === 'PROVISIONAL' || (p.status === 'DISCONTINUED' && p.offers > 0))) return false;
    return true;
  });
}

const column = createColumnHelper<MasterProductAdmin>();

/** SCR-706 Produkty katalogu (Figma 110:9020): master cards, lifecycle (5 statuses), offers, last change. */
export function ProductsScreen({ search, onSearch }: { search: ProductsSearch; onSearch: (patch: Partial<ProductsSearch>) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useMasterProductsQuery();
  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => filterProducts(all, search), [all, search]);
  const categories = React.useMemo(() => [...new Set(all.map((p) => p.categoryName))].sort(), [all]);
  const filtered = Boolean(search.q || search.category || search.status || search.noOffers || search.view);
  const clearFilters = () => onSearch({ q: undefined, category: undefined, status: undefined, noOffers: undefined, view: undefined });

  const openProduct = React.useCallback(
    (p: MasterProductAdmin, dialog?: string) =>
      void navigate({ to: '/admin/catalog/products/$id', params: { id: p.id }, search: dialog ? { dialog } : {} }),
    [navigate]
  );

  const columns: DataTableColumn<MasterProductAdmin>[] = React.useMemo(
    () => [
      column.accessor('name', {
        header: t('admin.catalogAdmin.products.columns.product'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('categoryName', {
        header: t('admin.catalogAdmin.products.columns.category'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '200px', mobile: 'subtitle' },
      }),
      column.accessor('offers', {
        header: t('admin.catalogAdmin.products.columns.offers'),
        cell: (info) => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '80px' },
      }),
      column.display({
        id: 'status',
        header: t('admin.catalogAdmin.products.columns.status'),
        cell: (info) => <ProductLifecycleChip product={info.row.original} />,
        enableSorting: false,
        meta: { type: 'status', width: '150px', mobile: 'trailing', label: t('admin.catalogAdmin.products.columns.status') },
      }),
      column.accessor('updatedAt', {
        header: t('admin.catalogAdmin.products.columns.updated'),
        cell: (info) => <TextCell>{formatDate(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '128px' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[
              { label: t('admin.catalogAdmin.products.edit'), icon: Pencil, onSelect: () => openProduct(info.row.original) },
              {
                label: t('admin.catalogAdmin.product.discontinue'),
                icon: Package,
                destructive: true,
                separated: true,
                disabled: info.row.original.status !== 'ACTIVE' && info.row.original.status !== 'PROVISIONAL',
                onSelect: () => openProduct(info.row.original, 'DLG-011'),
              },
            ]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openProduct, t]
  );

  const facetLabel = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);

  return (
    <ListPage
      header={{
        title: t('admin.catalogAdmin.products.title'),
        subtitle: t('admin.catalogAdmin.products.subtitle', { count: all.length, total: formatNumber(all.length), statuses: PRODUCT_LIFECYCLES.length }),
      }}
      table={{
        label: t('admin.catalogAdmin.products.tableLabel'),
        columns,
        data: rows,
        getRowId: (p) => p.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('admin.catalogAdmin.products.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: (p) => openProduct(p),
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('admin.catalogAdmin.empty.filteredTitle')}
            description={t('admin.catalogAdmin.empty.filteredDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={clearFilters}>
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('admin.catalogAdmin.products.empty.title')} description={t('admin.catalogAdmin.products.empty.description')} />
        ),
        toolbar: (table) => (
          <FilterBar
            search={{
              value: search.q ?? '',
              onChange: (q) => onSearch({ q: q || undefined }),
              placeholder: t('admin.catalogAdmin.products.searchPlaceholder'),
            }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.category')}
                  renderTriggerLabel={facetLabel(t('admin.catalogAdmin.filters.category'))}
                  allLabel={t('admin.platform.all')}
                  options={categories.map((c) => ({ value: c, label: c }))}
                  value={search.category ?? ''}
                  onValueChange={(category) => onSearch({ category: category || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.status')}
                  renderTriggerLabel={facetLabel(t('admin.catalogAdmin.filters.status'))}
                  allLabel={t('admin.platform.all')}
                  options={PRODUCT_LIFECYCLES.map((s) => ({ value: s, label: t(`admin.catalogAdmin.lifecycle.${s}`) }))}
                  value={search.status ?? ''}
                  onValueChange={(status) => onSearch({ status: (status || undefined) as ProductLifecycle | undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.noOffers')}
                  renderTriggerLabel={(o) => (o ? String(o.label) : t('admin.catalogAdmin.filters.noOffers'))}
                  allLabel={t('admin.platform.all')}
                  options={[{ value: 'yes', label: t('admin.catalogAdmin.filters.noOffersOnly') }]}
                  value={search.noOffers ?? ''}
                  onValueChange={(v) => onSearch({ noOffers: v === 'yes' ? 'yes' : undefined })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('admin.catalogAdmin.filters.view')}
                  renderTriggerLabel={(o) => `${t('admin.catalogAdmin.filters.view')}: ${String(o?.label ?? t('admin.platform.all'))}`}
                  options={[
                    { value: 'all', label: t('admin.platform.all') },
                    { value: 'attention', label: t('admin.catalogAdmin.filters.viewAttention') },
                  ]}
                  value={search.view ?? 'all'}
                  onValueChange={(view) => onSearch({ view: view === 'attention' ? 'attention' : undefined })}
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
          />
        ),
      }}
    />
  );
}
