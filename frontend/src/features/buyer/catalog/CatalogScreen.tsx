import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpDown, LayoutGrid, MessageSquarePlus, ShoppingCart, Table2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { activeOffers, bestOffer, lowestOfferPrice } from '@/api/catalog/offers-pricing';
import { useCatalogQuery } from '@/api/catalog/offers-queries';
import type { CatalogFilters, MasterProduct } from '@/api/catalog/offers-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { PageHeader } from '@/components/layout/PageHeader';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatMoney } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';
import { useCartStore } from '@/service/cart/cart-store';

import { AddToCartDialog } from '../cart/AddToCartDialog';

import { ProductTile } from './ProductTile';

export interface CatalogSearch extends CatalogFilters {
  view?: 'tiles' | 'table';
}

export interface CatalogScreenProps {
  search: CatalogSearch;
  onSearchChange: (patch: Partial<CatalogSearch>) => void;
}

const columnHelper = createColumnHelper<MasterProduct>();

/** SCR-102 Katalog produktów (84 SCR-102.01–06). Filters live in the URL. */
export function CatalogScreen({ search, onSearchChange }: CatalogScreenProps) {
  const { t } = useTranslation();
  const view = search.view ?? 'tiles';
  const filters: CatalogFilters = { q: search.q, category: search.category, seller: search.seller, availability: search.availability, sort: search.sort };
  const catalog = useCatalogQuery(filters);
  const cartCount = useCartStore((s) => s.items.length);
  const [adding, setAdding] = React.useState<MasterProduct | null>(null);

  const page = catalog.data;
  const items = page?.items ?? [];
  const highlightedId = React.useMemo(() => {
    let best: { id: string; price: number } | null = null;
    for (const p of items) {
      const offer = bestOffer(p);
      if (!offer) continue;
      const price = Number(lowestOfferPrice(offer));
      // "Najlepsza oferta" = product with the most sellers competing, tie → cheapest.
      const score = activeOffers(p).length * 1000 - price;
      if (!best || score > best.price) best = { id: p.id, price: score };
    }
    return best?.id;
  }, [items]);

  const categoryOptions = (page?.categories ?? []).map((c) => ({ value: c.id, label: c.name }));
  const sellerOptions = (page?.sellers ?? []).map((s) => ({ value: s.id, label: s.name }));
  const availabilityOptions = [{ value: 'now', label: t('buyer.catalogPage.inStockOnly') }];
  const sortOptions = [
    { value: 'relevance', label: t('buyer.catalogPage.sort.relevance') },
    { value: 'priceAsc', label: t('buyer.catalogPage.sort.priceAsc') },
    { value: 'priceDesc', label: t('buyer.catalogPage.sort.priceDesc') },
  ];

  const active: ActiveFilter[] = [];
  const optionLabel = (options: Array<{ value: string; label: React.ReactNode }>, value?: string) =>
    String(options.find((o) => o.value === value)?.label ?? value);
  if (search.category)
    active.push({
      id: 'category',
      label: `${t('buyer.catalogPage.facet.category')}: ${optionLabel(categoryOptions, search.category)}`,
      onRemove: () => onSearchChange({ category: undefined }),
    });
  if (search.seller)
    active.push({
      id: 'seller',
      label: `${t('buyer.catalogPage.facet.seller')}: ${optionLabel(sellerOptions, search.seller)}`,
      onRemove: () => onSearchChange({ seller: undefined }),
    });
  if (search.availability)
    active.push({ id: 'availability', label: t('buyer.catalogPage.inStockOnly'), onRemove: () => onSearchChange({ availability: undefined }) });
  if (search.q) active.push({ id: 'q', label: `„${search.q}”`, onRemove: () => onSearchChange({ q: undefined }) });

  const clearAll = () => onSearchChange({ q: undefined, category: undefined, seller: undefined, availability: undefined });

  const columns = React.useMemo<DataTableColumn<MasterProduct>[]>(
    () => [
      columnHelper.accessor('name', {
        header: t('buyer.catalogPage.table.product'),
        meta: { label: t('buyer.catalogPage.table.product'), mobile: 'title' },
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
      }),
      columnHelper.accessor('gtin', {
        header: 'GTIN',
        meta: { type: 'mono', label: 'GTIN', mobile: 'subtitle' },
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
      }),
      columnHelper.display({
        id: 'price',
        header: t('buyer.catalogPage.table.from'),
        meta: { type: 'number', label: t('buyer.catalogPage.table.from'), mobile: 'trailing' },
        cell: ({ row }) => {
          const offer = bestOffer(row.original);
          return <NumberCell>{offer ? formatMoney(lowestOfferPrice(offer)) : '—'}</NumberCell>;
        },
      }),
      columnHelper.display({
        id: 'offers',
        header: t('buyer.catalogPage.offers'),
        meta: { label: t('buyer.catalogPage.offers') },
        cell: ({ row }) => <TextCell>{t('buyer.catalogPage.sellers', { count: activeOffers(row.original).length })}</TextCell>,
      }),
      columnHelper.display({
        id: 'actions',
        header: '',
        meta: { type: 'actions', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            label={row.original.name}
            actions={[
              { label: t('buyer.catalogPage.add'), onSelect: () => setAdding(row.original), disabled: !bestOffer(row.original) },
            ]}
          />
        ),
      }),
    ],
    [t]
  );

  let body: React.ReactNode;
  if (catalog.isError) {
    body = <StateFrame type='error' onRetry={() => void catalog.refetch()} />;
  } else if (catalog.isPending) {
    body = <StateFrame type='loading' loadingPreset='card' loadingCount={6} className='grid gap-4 md:grid-cols-2 xl:grid-cols-3' />;
  } else if (items.length === 0) {
    body = (
      <StateFrame
        type='empty'
        title={search.q ? t('buyer.catalogPage.empty.title', { q: search.q }) : t('buyer.catalogPage.empty.titleNoQuery')}
        description={t('buyer.catalogPage.empty.description')}
        actions={
          <>
            {active.length ? (
              <Button variant='outline' onClick={clearAll}>
                {t('buyer.catalogPage.empty.clear')}
              </Button>
            ) : null}
            <Link to='/buyer/requests/new' className={buttonVariants()}>
              <MessageSquarePlus aria-hidden />
              {t('buyer.catalogPage.empty.ask')}
            </Link>
          </>
        }
      />
    );
  } else if (view === 'table') {
    body = (
      <DataTable
        label={t('buyer.catalogPage.title')}
        columns={columns}
        data={items}
        getRowId={(p) => p.id}
        loading={catalog.isFetching && !catalog.data}
      />
    );
  } else {
    body = (
      <ul className='grid gap-4 md:grid-cols-2 xl:grid-cols-3' aria-label={t('buyer.catalogPage.results')}>
        {items.map((product) => (
          <li key={product.id}>
            <ProductTile product={product} highlighted={product.id === highlightedId} onAdd={setAdding} />
          </li>
        ))}
      </ul>
    );
  }

  const adding0 = adding ? bestOffer(adding) ?? null : null;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        title={t('buyer.catalogPage.title')}
        subtitle={page ? t('buyer.catalogPage.subtitle', { count: page.totalProducts, sellers: page.totalSellers }) : '\u00a0'}
        actions={
          <>
            <Button
              variant='ghost'
              aria-pressed={view === 'table'}
              onClick={() => onSearchChange({ view: view === 'table' ? undefined : 'table' })}
            >
              {view === 'table' ? <LayoutGrid aria-hidden /> : <Table2 aria-hidden />}
              {view === 'table' ? t('buyer.catalogPage.viewTiles') : t('buyer.catalogPage.viewTable')}
            </Button>
            <Link to='/buyer/cart' className={buttonVariants({ variant: 'outline' })}>
              <ShoppingCart aria-hidden />
              {t('buyer.catalogPage.cart', { count: cartCount })}
            </Link>
          </>
        }
      />
      <FilterBar
        search={{ value: search.q ?? '', onChange: (q) => onSearchChange({ q: q || undefined }), placeholder: t('buyer.catalogPage.searchPlaceholder') }}
        filters={
          <>
            <FacetMenu
              label={t('buyer.catalogPage.facet.category')}
              options={categoryOptions}
              value={search.category ?? ''}
              allLabel={t('buyer.catalogPage.facet.all')}
              onValueChange={(v) => onSearchChange({ category: v || undefined })}
            />
            <FacetMenu
              label={t('buyer.catalogPage.facet.seller')}
              options={sellerOptions}
              value={search.seller ?? ''}
              allLabel={t('buyer.catalogPage.facet.all')}
              onValueChange={(v) => onSearchChange({ seller: v || undefined })}
            />
            <FacetMenu
              label={t('buyer.catalogPage.facet.availability')}
              options={availabilityOptions}
              value={search.availability ?? ''}
              allLabel={t('buyer.catalogPage.facet.any')}
              renderTriggerLabel={() => t('buyer.catalogPage.facet.availability')}
              onValueChange={(v) => onSearchChange({ availability: v || undefined })}
            />
          </>
        }
        trailing={
          <FacetMenu
            label={t('buyer.catalogPage.sort.label')}
            icon={ArrowUpDown}
            variant='ghost'
            align='end'
            options={sortOptions}
            value={search.sort ?? 'relevance'}
            onValueChange={(v) => onSearchChange({ sort: v === 'relevance' ? undefined : v })}
          />
        }
        activeFilters={active}
        onClearAll={clearAll}
        resultCount={items.length}
      />
      {body}
      <AddToCartDialog open={Boolean(adding)} onOpenChange={(o) => !o && setAdding(null)} product={adding} offer={adding0} />
    </div>
  );
}
