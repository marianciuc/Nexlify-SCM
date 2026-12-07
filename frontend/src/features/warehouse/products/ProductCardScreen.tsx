import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArchiveRestore, Bell, ExternalLink, History, Info, Pencil, Store, Tag } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useMarketEnabled } from '@/api/company';
import { useStockLevelsQuery, type StockLevel } from '@/api/warehouse';
import {
  publishBlockers,
  useProductMovementsQuery,
  useRestoreProductMutation,
  useProductQuery,
  type ProductMovementRow,
  type ProductView,
} from '@/api/warehouse/products';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataPagination } from '@/components/data/DataPagination';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access';
import { formatDateTime, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { TRADE_PATHS, formatNetPrice } from '../../trade/TradeAccess';
import { PrintLabelsDialog } from '../labels/PrintLabelsDialog';
import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';
import { useUserLabel } from '../shared/user-label';
import { StockLevelDialog, type StockLevelDialogProps } from '../stock/StockLevelDialog';

import { publishBlockedKey } from './product-model';
import { ProductDialog } from './ProductDialog';
import { ProductUnitsSection } from './ProductUnitsSection';
import { PublishProductDialog } from './PublishProductDialog';

const MOVEMENTS_PAGE_SIZE = 20;
const movementCol = createColumnHelper<ProductMovementRow>();
const levelCol = createColumnHelper<StockLevel>();
const signed = (value: number) =>
  `${value > 0 ? '+' : value < 0 ? '−' : ''}${formatNumber(Math.abs(value))}`;
const dash = (value: number | null | undefined) => (value == null ? '—' : formatNumber(value));

/** SCR-321 Towar — karta (84 SCR-321.01 Edytuj → DLG-320, .02 Wystaw na rynku → DLG-321, .03 Ustaw poziomy → DLG-302). */
export function ProductCardScreen({ productId }: { productId: string }) {
  const { t } = useTranslation();
  const query = useProductQuery(productId);
  const product = query.data;
  useCrumbLabel(product ? product.sku : undefined);
  const back = (
    <BackLink to='/supplier/inventory/products'>{t('warehouse.products.card.back')}</BackLink>
  );

  if (!product) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.products.card.title') }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  return <ProductCardContent product={product} back={back} />;
}

function ProductCardContent({ product, back }: { product: ProductView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const marketEnabled = useMarketEnabled();
  const canManage = useCan('product.manage');
  const canPublish = useCan('offer.manage');
  const canPrintLabels = useCan('labels.print');
  const userLabel = useUserLabel();
  const restore = useRestoreProductMutation();
  const toError = useWarehouseError();
  const editDialog = useUrlDialog('DLG-320');
  const publishDialog = useUrlDialog('DLG-321');
  const levelDialog = useUrlDialog('DLG-302');
  const labelsDialog = useUrlDialog('DLG-324');
  const [levelId, setLevelId] = React.useState<string | null>(null);
  const [page, setPage] = React.useState(1);
  const movements = useProductMovementsQuery(product.id, page - 1, MOVEMENTS_PAGE_SIZE);
  const movementRows = movements.data?.content ?? [];
  const stock = useStockLevelsQuery();
  const warehouses = useSellerWarehousesQuery();
  // One row per warehouse of the company: levels can be set before the first receipt (the server creates the row).
  const { levels, placeholders } = React.useMemo(() => {
    const own = (stock.data ?? []).filter(s => s.productName === product.name);
    const placeholders = new Map<string, NonNullable<StockLevelDialogProps['target']>>();
    const rows = [...own];
    for (const w of warehouses.data ?? []) {
      if (own.some(s => s.warehouseCode === w.code)) continue;
      const id = `new:${w.id}`;
      placeholders.set(id, {
        warehouseId: w.id,
        warehouseCode: w.code,
        productId: product.id,
        productName: product.name,
      });
      rows.push({
        id,
        productName: product.name,
        gtin: product.gtin ?? '',
        warehouseCode: w.code,
        onHand: 0,
        reserved: 0,
        blocked: 0,
        inTransit: null,
        reorderPoint: 0,
        max: null,
        reorderQty: null,
        notify: [],
        value: '0.00',
        batches: [],
      });
    }
    return { levels: rows, placeholders };
  }, [stock.data, warehouses.data, product.name, product.id, product.gtin]);
  const selectedLevel = levels.find(l => l.id === levelId) ?? null;
  const archived = product.status === 'ARCHIVED';
  const showPublish = marketEnabled && canPublish && !product.published && !archived;
  const blockers = publishBlockers(product);

  const levelColumns: DataTableColumn<StockLevel>[] = staticColumns([
    levelCol.accessor('warehouseCode', {
      header: t('warehouse.stock.columns.warehouse'),
      meta: { label: t('warehouse.stock.columns.warehouse'), mobile: 'title' },
    }),
    levelCol.accessor('onHand', {
      header: t('warehouse.stock.columns.onHand'),
      meta: { type: 'number', label: t('warehouse.stock.columns.onHand') },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    levelCol.accessor(s => s.onHand - s.reserved - s.blocked, {
      id: 'available',
      header: t('warehouse.stock.columns.available'),
      meta: { type: 'number', label: t('warehouse.stock.columns.available'), mobile: 'trailing' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    levelCol.accessor('reorderPoint', {
      header: t('warehouse.stockLevel.min'),
      meta: { type: 'number', label: t('warehouse.stockLevel.min') },
      cell: info => <NumberCell>{dash(info.getValue())}</NumberCell>,
    }),
    levelCol.accessor(s => s.max ?? null, {
      id: 'max',
      header: t('warehouse.stockLevel.max'),
      meta: { type: 'number', label: t('warehouse.stockLevel.max') },
      cell: info => <NumberCell>{dash(info.getValue())}</NumberCell>,
    }),
    levelCol.accessor(s => s.reorderQty ?? null, {
      id: 'reorderQty',
      header: t('warehouse.stockLevel.reorderQty'),
      meta: { type: 'number', label: t('warehouse.stockLevel.reorderQty') },
      cell: info => <NumberCell>{dash(info.getValue())}</NumberCell>,
    }),
    levelCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '140px', mobile: 'hidden' },
      cell: ({ row }) =>
        canManage ? (
          <div className='flex justify-end' data-row-interactive=''>
            <Button
              variant='ghost'
              size='sm'
              onClick={() => {
                setLevelId(row.original.id);
                levelDialog.openDialog();
              }}
            >
              <Bell aria-hidden />
              {t('warehouse.products.card.setLevels')}
            </Button>
          </div>
        ) : null,
    }),
  ]);

  const movementColumns: DataTableColumn<ProductMovementRow>[] = staticColumns([
    movementCol.accessor('at', {
      header: t('warehouse.batches.trace.columns.date'),
      meta: {
        label: t('warehouse.batches.trace.columns.date'),
        width: '160px',
        mobile: 'subtitle',
      },
      cell: info => <TextCell>{formatDateTime(info.getValue())}</TextCell>,
    }),
    movementCol.accessor('documentNumber', {
      header: t('warehouse.batches.trace.columns.document'),
      meta: {
        label: t('warehouse.batches.trace.columns.document'),
        width: '230px',
        mobile: 'title',
      },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    movementCol.accessor('kind', {
      header: t('warehouse.products.card.movements.kind'),
      meta: { label: t('warehouse.products.card.movements.kind'), width: '130px' },
      cell: info => (
        <TextCell>{t(`warehouse.products.card.movements.kinds.${info.getValue()}`)}</TextCell>
      ),
    }),
    movementCol.accessor('warehouseCode', {
      header: t('warehouse.stock.columns.warehouse'),
      meta: { label: t('warehouse.stock.columns.warehouse'), width: '90px' },
    }),
    movementCol.accessor('batchNo', {
      header: t('warehouse.products.card.movements.batch'),
      meta: { type: 'mono', label: t('warehouse.products.card.movements.batch'), width: '140px' },
      cell: info => <MonoCell>{info.getValue() ?? '—'}</MonoCell>,
    }),
    movementCol.accessor('quantity', {
      header: t('warehouse.batches.trace.columns.quantity'),
      meta: {
        type: 'number',
        label: t('warehouse.batches.trace.columns.quantity'),
        width: '110px',
        mobile: 'trailing',
      },
      cell: info => <NumberCell>{signed(info.getValue())}</NumberCell>,
    }),
    movementCol.accessor('actor', {
      header: t('warehouse.products.card.movements.actor'),
      meta: { label: t('warehouse.products.card.movements.actor') },
      cell: info => <TextCell>{userLabel(info.getValue())}</TextCell>,
    }),
    movementCol.accessor('orderNumber', {
      header: t('warehouse.products.card.movements.order'),
      meta: { label: t('warehouse.products.card.movements.order') },
      cell: info => <TextCell>{info.getValue() ?? '—'}</TextCell>,
    }),
    // direct sales and purchases (WS-2): only when a movement of the page has a counterparty
    ...(movementRows.some(m => m.counterpartyName)
      ? [
          movementCol.display({
            id: 'counterparty',
            header: t('trade.product.movements.counterparty'),
            meta: { label: t('trade.product.movements.counterparty'), width: '220px' },
            cell: ({ row }) => {
              const m = row.original;
              if (!m.counterpartyName) return <TextCell>—</TextCell>;
              return (
                <span className='block min-w-0 whitespace-normal break-words'>
                  {m.counterpartyId ? (
                    <Link to={TRADE_PATHS.counterparty(m.counterpartyId)} className='text-primary hover:underline'>
                      {m.counterpartyName}
                    </Link>
                  ) : (
                    m.counterpartyName
                  )}
                  {m.tradeOrderNumber ? (
                    <span className='type-mono type-caption block text-muted-foreground'>{m.tradeOrderNumber}</span>
                  ) : null}
                </span>
              );
            },
          }),
        ]
      : []),
  ]);

  const movementTotal = movements.data?.totalElements ?? 0;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: product.name,
          status: (
            <StatusChip
              tone={archived ? 'neutral' : 'success'}
              label={t(`warehouse.products.status.${product.status}`)}
              size='md'
            />
          ),
          subtitle: [product.sku, product.gtin ? `GTIN ${product.gtin}` : null]
            .filter(Boolean)
            .join(' · '),
          actions: (
            <>
              {canPrintLabels ? (
              <Button variant='outline' onClick={labelsDialog.openDialog}>
                <Tag aria-hidden />
                {t('warehouse.labels.print')}
              </Button>
              ) : null}
              {canManage && archived ? (
                <Button
                  variant='outline'
                  loading={restore.isPending}
                  onClick={() =>
                    restore.mutate(product.id, {
                      onSuccess: () => toast.success(t('warehouse.products.restore.done', { name: product.name })),
                      onError: error =>
                        toast.error(toError(error)?.title ?? t('warehouse.errors.generic.title'), {
                          description: toError(error)?.description,
                        }),
                    })
                  }
                >
                  <ArchiveRestore aria-hidden />
                  {t('warehouse.products.actions.restore')}
                </Button>
              ) : null}
              {showPublish ? (
                <Button
                  variant='outline'
                  onClick={publishDialog.openDialog}
                  disabled={blockers.length > 0}
                >
                  <Store aria-hidden />
                  {t('warehouse.products.actions.publish')}
                </Button>
              ) : null}
              {canManage ? (
                <Button onClick={editDialog.openDialog}>
                  <Pencil aria-hidden />
                  {t('warehouse.products.actions.edit')}
                </Button>
              ) : null}
            </>
          ),
        }}
      >
        <Section title={t('warehouse.products.card.data')}>
          <KeyValueList
            items={[
              {
                id: 'sku',
                label: t('warehouse.products.columns.sku'),
                value: product.sku,
                mono: true,
              },
              {
                id: 'gtin',
                label: t('warehouse.products.columns.gtin'),
                value: product.gtin ?? '—',
                mono: true,
              },
              {
                id: 'brand',
                label: t('warehouse.products.dialog.brand'),
                value: product.brand?.trim() || '—',
              },
              {
                id: 'group',
                label: t('warehouse.products.dialog.groupName'),
                value: product.groupName?.trim() || '—',
              },
              {
                id: 'unit',
                label: t('warehouse.products.dialog.baseUnit'),
                value: product.baseUnitLabel || product.baseUnit || '—',
              },
              {
                id: 'vat',
                label: t('warehouse.products.dialog.vatRate'),
                value:
                  product.vatRate === 'ZW'
                    ? t('warehouse.products.dialog.vatExempt')
                    : `${product.vatRate} %`,
              },
              {
                id: 'policy',
                label: t('warehouse.products.dialog.batchPolicy'),
                value: t(`warehouse.products.batchPolicy.${product.batchPolicy}`),
              },
              {
                id: 'shelf',
                label: t('warehouse.products.dialog.minShelfDays'),
                value: t('warehouse.products.card.days', { count: product.minShelfDays }),
              },
              {
                id: 'weight',
                label: t('warehouse.products.dialog.weightKg'),
                value: !product.weightKg ? '—' : `${formatNumber(product.weightKg)} kg`,
              },
              // the key is absent for a role without trade prices: nothing is shown, not a dash
              ...(product.salePriceNet !== undefined
                ? [
                    {
                      id: 'salePrice',
                      label: t('trade.product.salePriceNet'),
                      value:
                        product.salePriceNet === null
                          ? t('trade.product.salePriceNone')
                          : formatNetPrice(product.salePriceNet),
                    },
                  ]
                : []),
              {
                id: 'dims',
                label: t('warehouse.products.dialog.dimensionsMm'),
                value: product.dimensionsMm?.trim() || '—',
              },
            ]}
          />
        </Section>

        {marketEnabled ? (
          <Section title={t('warehouse.products.card.publication.title')}>
            {product.published ? (
              <div className='flex flex-wrap items-center gap-3'>
                <StatusChip tone='info' label={t('warehouse.products.publication.published')} />
                {product.offerStatus ? (
                  <span className='type-caption text-muted-foreground'>
                    {t('warehouse.products.card.publication.offerStatus', {
                      status: product.offerStatus,
                    })}
                  </span>
                ) : null}
                <Link
                  to='/supplier/offers/$offerId'
                  params={{ offerId: product.id }}
                  className={buttonVariants({ variant: 'outline', size: 'sm' })}
                >
                  <ExternalLink aria-hidden />
                  {t('warehouse.products.card.publication.open')}
                </Link>
              </div>
            ) : (
              <div className='flex flex-col items-start gap-3'>
                <p className='type-body text-muted-foreground'>
                  {t('warehouse.products.card.publication.none')}
                </p>
                {blockers.length > 0 && !archived ? (
                  <InfoNote icon={Info} iconClassName='mt-0' className='items-center'>
                    {t(`warehouse.products.publishBlocked.${publishBlockedKey(blockers)}`)}
                  </InfoNote>
                ) : null}
                {blockers.length > 0 && !archived && canManage ? (
                  <Button variant='outline' size='sm' onClick={editDialog.openDialog}>
                    <Pencil aria-hidden />
                    {t('warehouse.products.publishBlocked.action')}
                  </Button>
                ) : null}
              </div>
            )}
          </Section>
        ) : null}

        <ProductUnitsSection product={product} canEdit={canManage && !archived} />

        <Section
          title={t('warehouse.products.card.levels.title')}
          description={t('warehouse.products.card.levels.description')}
          flush
        >
          <DataTable
            label={t('warehouse.products.card.levels.title')}
            columns={levelColumns}
            data={levels}
            getRowId={l => l.id}
            loading={stock.isLoading}
            stickyHeader={false}
            empty={<EmptyState size='inline' title={t('warehouse.products.card.levels.empty')} />}
          />
        </Section>

        <Section title={t('warehouse.products.card.movements.title')} flush>
          <DataTable
            label={t('warehouse.products.card.movements.title')}
            columns={movementColumns}
            data={movementRows}
            getRowId={(m, i) => `${m.documentNumber}-${m.batchNo}-${i}`}
            loading={movements.isLoading}
            stickyHeader={false}
            empty={
              <EmptyState
                size='inline'
                icon={History}
                title={t('warehouse.products.card.movements.empty')}
              />
            }
            footer={
              movementTotal > MOVEMENTS_PAGE_SIZE ? (
                <DataPagination
                  type='simple'
                  page={page}
                  pageSize={MOVEMENTS_PAGE_SIZE}
                  total={movementTotal}
                  onPageChange={setPage}
                />
              ) : undefined
            }
          />
        </Section>
      </DetailPage>
      <ProductDialog
        product={product}
        open={editDialog.open}
        onOpenChange={editDialog.onOpenChange}
      />
      <PublishProductDialog
        product={product}
        open={publishDialog.open}
        onOpenChange={publishDialog.onOpenChange}
      />
      <PrintLabelsDialog
        open={labelsDialog.open && canPrintLabels}
        onOpenChange={labelsDialog.onOpenChange}
        subject={{ kind: 'products', items: [{ productId: product.id, name: product.name }] }}
      />
      <StockLevelDialog
        stock={selectedLevel}
        target={selectedLevel ? placeholders.get(selectedLevel.id) : undefined}
        open={levelDialog.open && Boolean(selectedLevel)}
        onOpenChange={levelDialog.onOpenChange}
      />
    </>
  );
}
