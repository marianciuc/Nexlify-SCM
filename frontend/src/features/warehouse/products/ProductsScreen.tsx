import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Archive, ArchiveRestore, Eye, Package, PackageSearch, Pencil, Plus, Store, Tag } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useMarketEnabled } from '@/api/company';
import {
  useArchiveProductMutation,
  useRestoreProductMutation,
  publishBlockers,
  useProductsQuery,
  type ProductStatus,
  type ProductView,
} from '@/api/warehouse/products';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { FacetFilter } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { PrintLabelsDialog } from '../labels/PrintLabelsDialog';
import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';

import { productPath, publishBlockedKey } from './product-model';
import { ProductDialog } from './ProductDialog';
import { PublishProductDialog } from './PublishProductDialog';

const PAGE_SIZE = 20;
const col = createColumnHelper<ProductView>();

/** SCR-320 Towary (84 SCR-320.01 Dodaj → DLG-320, .02 wiersz → SCR-321, .03 Wystaw na rynku → DLG-321). */
export function ProductsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const marketEnabled = useMarketEnabled();
  const canManage = useCan('product.manage');
  const canCreate = useCan('product.create');
  const canPrintLabels = useCan('labels.print');
  const canPublish = useCan('offer.manage');
  const editDialog = useUrlDialog('DLG-320');
  const publishDialog = useUrlDialog('DLG-321');
  const archive = useArchiveProductMutation();
  const restore = useRestoreProductMutation();
  const toError = useWarehouseError();
  const [search, setSearch] = React.useState('');
  const [showArchived, setShowArchived] = React.useState(false);
  const [page, setPage] = React.useState(1);
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const [archiving, setArchiving] = React.useState<ProductView | null>(null);
  const [labelsFor, setLabelsFor] = React.useState<ProductView | null>(null);

  const status: ProductStatus | '' = showArchived ? '' : 'ACTIVE';
  const query = useProductsQuery({ q: search, status, page: page - 1, size: PAGE_SIZE });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const selected = rows.find(p => p.id === selectedId) ?? null;

  const edit = (id: string | null) => {
    setSelectedId(id);
    editDialog.openDialog();
  };
  const publish = (id: string) => {
    setSelectedId(id);
    publishDialog.openDialog();
  };
  const open = (p: ProductView) => void navigate({ to: productPath(p.id) });

  const columns: DataTableColumn<ProductView>[] = staticColumns([
    col.accessor('sku', {
      header: t('warehouse.products.columns.sku'),
      meta: {
        type: 'mono',
        label: t('warehouse.products.columns.sku'),
        width: '150px',
        mobile: 'subtitle',
      },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('name', {
      header: t('warehouse.products.columns.name'),
      meta: { label: t('warehouse.products.columns.name'), mobile: 'title' },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    col.accessor('gtin', {
      header: t('warehouse.products.columns.gtin'),
      meta: { type: 'mono', label: t('warehouse.products.columns.gtin'), width: '150px' },
      cell: info => <MonoCell>{info.getValue() ?? '—'}</MonoCell>,
    }),
    col.accessor('baseUnitLabel', {
      header: t('warehouse.products.columns.unit'),
      meta: { label: t('warehouse.products.columns.unit'), width: '80px' },
    }),
    col.display({
      id: 'publication',
      header: t('warehouse.products.columns.publication'),
      meta: { type: 'status', label: t('warehouse.products.columns.publication'), width: '150px' },
      cell: ({ row }) => (
        <StatusCell>
          {row.original.published ? (
            <StatusChip tone='info' label={t('warehouse.products.publication.published')} />
          ) : (
            <span className='text-muted-foreground'>—</span>
          )}
        </StatusCell>
      ),
    }),
    col.accessor('status', {
      header: t('warehouse.products.columns.status'),
      meta: {
        type: 'status',
        label: t('warehouse.products.columns.status'),
        width: '130px',
        mobile: 'trailing',
      },
      cell: info => (
        <StatusCell>
          <StatusChip
            tone={info.getValue() === 'ACTIVE' ? 'success' : 'neutral'}
            label={t(`warehouse.products.status.${info.getValue()}`)}
          />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => {
        const p = row.original;
        return (
          <ActionsCell
            actions={[
              { label: t('warehouse.products.actions.open'), icon: Eye, onSelect: () => open(p) },
              ...(canPrintLabels
                ? [{ label: t('warehouse.labels.print'), icon: Tag, onSelect: () => setLabelsFor(p) }]
                : []),
              ...(canManage
                ? [
                    {
                      label: t('warehouse.products.actions.edit'),
                      icon: Pencil,
                      onSelect: () => edit(p.id),
                    },
                  ]
                : []),
              ...(marketEnabled && canPublish && !p.published && p.status === 'ACTIVE'
                ? publishBlockers(p).length === 0
                  ? [
                      {
                        label: t('warehouse.products.actions.publish'),
                        icon: Store,
                        onSelect: () => publish(p.id),
                      },
                    ]
                  : [
                      // The backend answers 400 without a GTIN and a category: say so, and lead to the edit dialog.
                      {
                        label: t('warehouse.products.actions.publish'),
                        icon: Store,
                        disabled: true,
                        onSelect: () => undefined,
                      },
                      {
                        label: t(
                          `warehouse.products.publishBlocked.${publishBlockedKey(publishBlockers(p))}`
                        ),
                        icon: Pencil,
                        disabled: !canManage,
                        onSelect: () => edit(p.id),
                      },
                    ]
                : []),
              ...(canManage && p.status === 'ARCHIVED'
                ? [
                    {
                      label: t('warehouse.products.actions.restore'),
                      icon: ArchiveRestore,
                      separated: true,
                      onSelect: () => restoreProduct(p),
                    },
                  ]
                : []),
              ...(canManage && p.status === 'ACTIVE'
                ? [
                    {
                      label: t('warehouse.products.actions.archive'),
                      icon: Archive,
                      destructive: true,
                      separated: true,
                      onSelect: () => {
                        archive.reset();
                        setArchiving(p);
                      },
                    },
                  ]
                : []),
            ]}
          />
        );
      },
    }),
  ]);

  const activeFilters: ActiveFilter[] = showArchived
    ? [
        {
          id: 'archived',
          label: t('warehouse.products.filters.archivedChip'),
          onRemove: () => setShowArchived(false),
        },
      ]
    : [];
  const hasFilters = activeFilters.length > 0 || search.trim().length > 0;
  const clearAll = () => {
    setSearch('');
    setShowArchived(false);
    setPage(1);
  };

  const confirmArchive = async () => {
    if (!archiving) return;
    await archive.mutateAsync(archiving.id);
    toast.success(t('warehouse.products.archive.done', { name: archiving.name }));
    setArchiving(null);
  };
  const archiveError = toError(archive.error);
  const restoreProduct = (p: ProductView) =>
    restore.mutate(p.id, {
      onSuccess: () => toast.success(t('warehouse.products.restore.done', { name: p.name })),
      onError: error => toast.error(toError(error)?.title ?? t('warehouse.errors.generic.title'), { description: toError(error)?.description }),
    });

  return (
    <>
      <ListPage<ProductView>
        header={{
          title: t('warehouse.products.title'),
          count: query.isLoading || query.isError ? undefined : formatNumber(total),
          subtitle: t('warehouse.products.subtitle'),
          actions: canCreate ? (
            <Button onClick={() => edit(null)}>
              <Plus aria-hidden />
              {t('warehouse.products.add')}
            </Button>
          ) : undefined,
        }}
        filters={{
          search: {
            value: search,
            onChange: value => {
              setSearch(value);
              setPage(1);
            },
            placeholder: t('warehouse.products.filters.search'),
          },
          filters: (
            <FacetFilter
              icon={Package}
              label={t('warehouse.products.filters.status')}
              options={[
                { value: 'archived', label: t('warehouse.products.filters.archivedOption') },
              ]}
              selected={showArchived ? ['archived'] : []}
              onChange={next => {
                setShowArchived(next.length > 0);
                setPage(1);
              }}
            />
          ),
          activeFilters,
          onClearAll: clearAll,
          resultCount: hasFilters ? total : undefined,
        }}
        table={{
          label: t('warehouse.products.tableLabel'),
          columns,
          data: rows,
          getRowId: p => p.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: open,
          empty: hasFilters ? (
            <EmptyState
              size='inline'
              icon={PackageSearch}
              title={t('warehouse.products.filteredEmpty')}
              actions={
                <Button variant='outline' onClick={clearAll}>
                  {t('warehouse.products.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState
              size='inline'
              icon={Package}
              title={t('warehouse.products.empty.title')}
              description={t('warehouse.products.empty.description')}
              actions={
                canCreate ? (
                  <Button onClick={() => edit(null)}>
                    <Plus aria-hidden />
                    {t('warehouse.products.empty.add')}
                  </Button>
                ) : undefined
              }
            />
          ),
        }}
        pagination={
          total > PAGE_SIZE
            ? { page, pageSize: PAGE_SIZE, total, onPageChange: setPage, type: 'simple' }
            : undefined
        }
      />
      <ProductDialog
        product={selected}
        open={editDialog.open}
        onOpenChange={editDialog.onOpenChange}
      />
      <PrintLabelsDialog
        open={labelsFor !== null}
        onOpenChange={open => !open && setLabelsFor(null)}
        subject={{ kind: 'products', items: labelsFor ? [{ productId: labelsFor.id, name: labelsFor.name }] : [] }}
      />
      <PublishProductDialog
        product={selected}
        open={publishDialog.open && Boolean(selected)}
        onOpenChange={publishDialog.onOpenChange}
      />
      <ConfirmDialog
        open={archiving !== null}
        onOpenChange={next => !next && setArchiving(null)}
        type='destructive'
        title={t('warehouse.products.archive.title', { name: archiving?.name ?? '' })}
        description={t('warehouse.products.archive.description')}
        confirmLabel={t('warehouse.products.archive.confirm')}
        onConfirm={confirmArchive}
      >
        {archiveError ? (
          <p role='alert' className='type-caption text-destructive'>
            {`${archiveError.title}. ${archiveError.description}`}
          </p>
        ) : null}
      </ConfirmDialog>
    </>
  );
}
