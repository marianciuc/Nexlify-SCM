import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Check, ClipboardList, ExternalLink, Shuffle, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  MIXUP_STATUSES,
  useDecideMixupMutation,
  useMixupHintsQuery,
  type MixupHint,
  type MixupStatus,
} from '@/api/warehouse/mixups';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { formatDate } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';
import { usePagedRows } from '../shared/use-paged-rows';
import { NewStocktakeDialog } from '../stocktake/NewStocktakeDialog';

import {
  MixupStatusChip,
  qtyText,
  scorePercent,
  useDecisionText,
  valueDiffText,
} from './mixup-model';

const col = createColumnHelper<MixupHint>();

/** SCR-323 Przesory: hints that two products were swapped, from stocktakes and from the nightly movement rules. */
export function MixupsScreen() {
  const { t } = useTranslation();
  const canDecide = useCan('mixup.decide');
  const canStocktake = useCan('warehouseDocs.manage');
  // valueDiff is a cost figure: roles without cost rights neither get it from the server nor see its column
  const canViewCost = useCan('stock.viewCost');
  const warehousesQuery = useSellerWarehousesQuery();
  const warehouseList = (warehousesQuery.data ?? []).map(w => ({ id: w.id, code: w.code, name: w.name }));
  const [status, setStatus] = React.useState<MixupStatus | ''>('NEW');
  const [warehouseId, setWarehouseId] = React.useState('');
  const query = useMixupHintsQuery({ status, warehouseId: warehouseId || undefined });
  const accept = useDecideMixupMutation('accept');
  const dismiss = useDecideMixupMutation('dismiss');
  const toError = useWarehouseError();
  const decisionText = useDecisionText();
  const [stocktakeFor, setStocktakeFor] = React.useState<MixupHint | null>(null);

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const { pageRows, pagination } = usePagedRows(rows, `${status}|${warehouseId}`);
  const busyId = accept.isPending ? accept.variables : dismiss.isPending ? dismiss.variables : null;
  const decideError = accept.error ?? dismiss.error;

  const decide = (kind: 'accept' | 'dismiss', hint: MixupHint) =>
    (kind === 'accept' ? accept : dismiss).mutate(hint.id, {
      onSuccess: () =>
        toast.success(t(kind === 'accept' ? 'warehouse.mixups.accepted' : 'warehouse.mixups.dismissed')),
    });

  const columns: DataTableColumn<MixupHint>[] = staticColumns([
    col.accessor('shortageProductName', {
      header: t('warehouse.mixups.columns.shortage'),
      meta: { label: t('warehouse.mixups.columns.shortage'), mobile: 'title' },
      cell: ({ row }) => (
        <TextCell title={row.original.shortageProductName} className='line-clamp-2 whitespace-normal break-words'>
          {row.original.shortageProductName}
        </TextCell>
      ),
    }),
    col.accessor('shortageQty', {
      header: t('warehouse.mixups.columns.shortageQty'),
      meta: { type: 'number', label: t('warehouse.mixups.columns.shortageQty'), width: '64px' },
      cell: info => <NumberCell>{`−${qtyText(info.getValue())}`}</NumberCell>,
    }),
    col.accessor('surplusProductName', {
      header: t('warehouse.mixups.columns.surplus'),
      meta: { label: t('warehouse.mixups.columns.surplus') },
      cell: ({ row }) => (
        <TextCell title={row.original.surplusProductName} className='line-clamp-2 whitespace-normal break-words'>
          {row.original.surplusProductName}
        </TextCell>
      ),
    }),
    col.accessor('surplusQty', {
      header: t('warehouse.mixups.columns.surplusQty'),
      meta: { type: 'number', label: t('warehouse.mixups.columns.surplusQty'), width: '64px' },
      cell: info => <NumberCell>{`+${qtyText(info.getValue())}`}</NumberCell>,
    }),
    col.accessor('score', {
      header: t('warehouse.mixups.columns.score'),
      meta: { type: 'number', label: t('warehouse.mixups.columns.score'), width: '72px' },
      cell: info => <NumberCell>{scorePercent(info.getValue())}</NumberCell>,
    }),
    col.display({
      id: 'source',
      header: t('warehouse.mixups.columns.source'),
      meta: { label: t('warehouse.mixups.columns.source'), width: '160px' },
      cell: ({ row }) => {
        const hint = row.original;
        const when = hint.stocktakeStartedAt ?? hint.createdAt;
        return (
          <span className='flex min-w-0 flex-col' data-testid='mixup-source'>
            <span>{t(`warehouse.mixups.sources.${hint.source}`)}</span>
            {hint.stocktakeId ? (
              <Link
                to='/supplier/inventory/stocktakes/$id'
                params={{ id: hint.stocktakeId }}
                className='font-mono type-caption text-primary hover:underline'
                data-row-interactive=''
              >
                {hint.stocktakeNumber ?? hint.stocktakeId}
              </Link>
            ) : null}
            <span className='type-caption text-muted-foreground'>
              {[hint.warehouseCode, formatDate(when)].filter(Boolean).join(' · ')}
            </span>
          </span>
        );
      },
    }),
    ...(canViewCost
      ? [
          col.display({
            id: 'valueDiff',
            header: t('warehouse.mixups.columns.valueDiff'),
            meta: { type: 'number', label: t('warehouse.mixups.columns.valueDiff'), width: '90px' },
            cell: ({ row }) => <NumberCell>{valueDiffText(row.original)}</NumberCell>,
          }),
        ]
      : []),
    col.accessor('status', {
      header: t('warehouse.mixups.columns.status'),
      meta: { type: 'status', label: t('warehouse.mixups.columns.status'), width: '180px', mobile: 'trailing' },
      cell: ({ row }) => {
        const text = decisionText(row.original);
        return (
          <StatusCell>
            <span className='flex min-w-0 max-w-56 flex-col items-start gap-1 py-1' data-testid='mixup-status-cell'>
              <MixupStatusChip status={row.original.status} />
              {text ? (
                <span className='type-caption whitespace-normal break-words text-muted-foreground'>{text}</span>
              ) : null}
            </span>
          </StatusCell>
        );
      },
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '140px', mobile: 'hidden' },
      cell: ({ row }) => {
        const hint = row.original;
        const open = hint.status === 'NEW' && hint.decidable;
        const fromStocktake = hint.source === 'STOCKTAKE' && hint.stocktakeId;
        return (
          <div className='flex flex-wrap items-center justify-end gap-1' data-row-interactive=''>
            {fromStocktake ? (
              <Link
                to='/supplier/inventory/stocktakes/$id'
                params={{ id: hint.stocktakeId! }}
                className='inline-flex h-8 items-center px-2 text-primary hover:bg-accent'
                title={t('warehouse.mixups.openStocktake')}
                aria-label={t('warehouse.mixups.openStocktake')}
              >
                <ExternalLink aria-hidden className='size-4' />
              </Link>
            ) : open && canStocktake ? (
              <Button variant='outline' size='sm' onClick={() => setStocktakeFor(hint)}>
                <ClipboardList aria-hidden />
                {t('warehouse.mixups.createStocktake')}
              </Button>
            ) : null}
            {open && canDecide ? (
              <>
                {fromStocktake ? (
                  <Button
                    size='sm'
                    onClick={() => decide('accept', hint)}
                    loading={busyId === hint.id && accept.isPending}
                    disabled={busyId === hint.id}
                  >
                    <Check aria-hidden />
                    {t('warehouse.mixups.accept')}
                  </Button>
                ) : null}
                <Button
                  variant='ghost'
                  size='sm'
                  onClick={() => decide('dismiss', hint)}
                  loading={busyId === hint.id && dismiss.isPending}
                  disabled={busyId === hint.id}
                >
                  <X aria-hidden />
                  {t('warehouse.mixups.dismiss')}
                </Button>
              </>
            ) : null}
          </div>
        );
      },
    }),
  ]);

  const error = toError(decideError);

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      <ListPage<MixupHint>
        header={{
          title: t('warehouse.mixups.title'),
          subtitle: t('warehouse.mixups.subtitle'),
        }}
        above={error ? <OperationErrorBanner error={error} /> : null}
        pagination={pagination}
        table={{
          label: t('warehouse.mixups.title'),
          columns,
          data: pageRows,
          getRowId: h => h.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          empty: (
            <EmptyState
              size='inline'
              icon={Shuffle}
              title={t(status === 'NEW' ? 'warehouse.mixups.empty.NEW' : 'warehouse.mixups.empty.other')}
              description={t('warehouse.mixups.empty.description')}
            />
          ),
          toolbar: () => (
            <FilterBar
              filters={
                <>
                  <FacetMenu
                    label={t('warehouse.mixups.filters.status')}
                    allLabel={t('warehouse.mixups.filters.all')}
                    options={MIXUP_STATUSES.map(value => ({
                      value,
                      label: t(`warehouse.mixups.status.${value}`),
                    }))}
                    value={status}
                    onValueChange={value => setStatus(value as MixupStatus | '')}
                  />
                  {warehouseList.length > 1 ? (
                    <FacetMenu
                      label={t('warehouse.mixups.filters.warehouse')}
                      allLabel={t('warehouse.mixups.filters.all')}
                      options={warehouseList.map(w => ({ value: w.id, label: `${w.code} · ${w.name}` }))}
                      value={warehouseId}
                      onValueChange={setWarehouseId}
                    />
                  ) : null}
                </>
              }
              resultCount={rows.length}
            />
          ),
        }}
      />
      <InfoNote icon={Shuffle} iconClassName='mt-0'>
        {canDecide ? t('warehouse.mixups.note') : t('warehouse.mixups.noteReadOnly')}
      </InfoNote>
      <NewStocktakeDialog
        open={stocktakeFor !== null}
        onOpenChange={open => (open ? undefined : setStocktakeFor(null))}
        focus={
          stocktakeFor
            ? {
                warehouseId: stocktakeFor.warehouseId,
                products: [stocktakeFor.shortageProductName, stocktakeFor.surplusProductName],
              }
            : undefined
        }
      />
    </div>
  );
}
