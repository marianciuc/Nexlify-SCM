import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowLeftRight, Check, CircleCheck, Plus, RefreshCw, Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isScenario } from '@/api/fixture-scenario';
import {
  stocktakeLineState,
  useMoveStocktakeReservationMutation,
  useRecountStocktakeMutation,
  useSaveStocktakeCountsMutation,
  useStocktakeQuery,
  type StocktakeLine,
} from '@/api/warehouse/stocktakes';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataPagination } from '@/components/data/DataPagination';
import { DataTable } from '@/components/data/DataTable';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
  type RowAction,
} from '@/components/data/DataTableCells';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Progress } from '@/components/ui/progress';
import { useCan } from '@/lib/access';
import { formatDateTime, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { StocktakeMixupPanel } from '../mixups/StocktakeMixupPanel';
import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';
import { usePagedRows } from '../shared/use-paged-rows';
import { useUserLabel } from '../shared/user-label';

import { AddStocktakeLineDialog } from './AddStocktakeLineDialog';
import { PostStocktakeDialog } from './PostStocktakeDialog';
import { signed, stocktakeScope, useStocktakeZones } from './stocktake-model';


const col = createColumnHelper<StocktakeLine>();

/** SCR-312 Arkusz spisu (84 SCR-312.01 Zapisz liczenie, .02 Przelicz ponownie, .03 → DLG-309). */
export function StocktakeSheetScreen({ stocktakeId }: { stocktakeId: string }) {
  const { t } = useTranslation();
  const query = useStocktakeQuery(stocktakeId);
  const zones = useStocktakeZones();
  const save = useSaveStocktakeCountsMutation();
  const recount = useRecountStocktakeMutation();
  const moveReservation = useMoveStocktakeReservationMutation();
  const postDialog = useUrlDialog('DLG-309');
  const addLineDialog = useUrlDialog('DLG-325');
  const canCount = useCan('warehouseDocs.manage');
  const canPost = useCan('warehouseDocs.approve');
  const toError = useWarehouseError();
  const userLabel = useUserLabel();
  const [drafts, setDrafts] = React.useState<Record<string, string>>({});
  // X1 frame (132:37183) is reachable with `?scenario=shortageReserved` or by posting a reserved shortage.
  const [shortage, setShortage] = React.useState(() => isScenario('shortageReserved'));

  const back = (
    <BackLink to='/supplier/inventory/stocktakes' variant='link'>{t('warehouse.stocktake.sheet.back')}</BackLink>
  );

  const stocktake = query.data;
  // the URL may carry the stocktake's id; the crumb shows its number
  useCrumbLabel(stocktake?.number);
  const { pageRows: linePage, pagination: linePagination } = usePagedRows(stocktake?.lines ?? [], stocktakeId);
  if (!stocktake) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.stocktake.sheet.title', { number: stocktakeId }) }}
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

  const counting = stocktake.status === 'OPEN' || stocktake.status === 'COUNTING';
  const closed = stocktake.status === 'POSTED' || stocktake.status === 'APPROVED' || stocktake.status === 'CANCELLED';
  const states = stocktake.lines.map(stocktakeLineState);
  const pending = states.filter(s => s === 'PENDING').length;
  const counted = stocktake.positions - pending;
  const needsRecount = states.some(s => s === 'RECOUNT');
  const canRecount = !closed && states.some(s => s === 'RECOUNT' || s === 'RESERVED' || s === 'CONFIRMED');
  const reservedLine = stocktake.lines.find(l => stocktakeLineState(l) === 'RESERVED');

  const counts: Record<string, number> = {};
  for (const [lineId, raw] of Object.entries(drafts)) {
    const value = Number(raw.replace(',', '.'));
    if (raw.trim() !== '' && Number.isInteger(value) && value >= 0) counts[lineId] = value;
  }
  const canSave = counting && Object.keys(counts).length > 0;
  const lastError = toError(save.error ?? recount.error ?? moveReservation.error);

  const saveCounts = () =>
    save.mutate(
      { id: stocktake.id, counts },
      {
        onSuccess: () => {
          setDrafts({});
          toast.success(t('warehouse.stocktake.sheet.saved'));
        },
      }
    );
  const recountLines = (lineId?: string) => {
    setShortage(false);
    recount.mutate({ id: stocktake.id, lineId });
  };

  const columns: DataTableColumn<StocktakeLine>[] = staticColumns([
    col.accessor('location', {
      header: t('warehouse.stocktake.sheet.columns.location'),
      meta: { type: 'mono', label: t('warehouse.stocktake.sheet.columns.location'), width: '110px', mobile: 'subtitle' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('batchNo', {
      header: t('warehouse.stocktake.sheet.columns.batch'),
      meta: { type: 'mono', label: t('warehouse.stocktake.sheet.columns.batch'), width: '120px' },
      cell: ({ row, getValue }) =>
        row.original.added && !closed ? (
          // the batch of an added line exists only after posting
          <MonoCell>—</MonoCell>
        ) : (
          <MonoCell>
            <Link
              to='/supplier/inventory/batches/$batchId'
              params={{ batchId: getValue() }}
              className='hover:text-primary hover:underline'
            >
              {getValue()}
            </Link>
          </MonoCell>
        ),
    }),
    col.accessor('productName', {
      header: t('warehouse.stocktake.sheet.columns.product'),
      meta: { label: t('warehouse.stocktake.sheet.columns.product'), mobile: 'title' },
      cell: ({ row }) => (
        <span className='flex min-w-0 flex-col'>
          <TextCell title={row.original.productName}>{row.original.productName}</TextCell>
          {row.original.added ? (
            <span className='type-caption text-muted-foreground' data-testid='added-line'>
              {row.original.addedBy || row.original.addedAt
                ? t('warehouse.stocktake.sheet.addedLineBy', {
                    user: userLabel(row.original.addedBy),
                    at: row.original.addedAt ? formatDateTime(row.original.addedAt) : '—',
                  })
                : t('warehouse.stocktake.sheet.addedLine')}
            </span>
          ) : null}
        </span>
      ),
    }),
    col.accessor('expected', {
      header: t('warehouse.stocktake.sheet.columns.expected'),
      meta: { type: 'number', label: t('warehouse.stocktake.sheet.columns.expected'), width: '140px' },
      cell: ({ row }) => (
        <NumberCell>
          {stocktake.blind && row.original.counted === null ? (
            <span title={t('warehouse.stocktake.sheet.blindHidden')}>•••</span>
          ) : (
            formatNumber(row.original.expected)
          )}
        </NumberCell>
      ),
    }),
    col.accessor('counted', {
      header: t('warehouse.stocktake.sheet.columns.counted'),
      meta: { type: 'number', label: t('warehouse.stocktake.sheet.columns.counted'), width: '130px' },
      cell: ({ row }) => {
        const line = row.original;
        if (line.counted !== null) return <NumberCell>{formatNumber(line.counted)}</NumberCell>;
        if (!counting) return <NumberCell>—</NumberCell>;
        return (
          <Input
            inputMode='numeric'
            value={drafts[line.id] ?? ''}
            onChange={event => setDrafts(prev => ({ ...prev, [line.id]: event.target.value }))}
            aria-label={t('warehouse.stocktake.sheet.countFor', { location: line.location, batch: line.batchNo })}
            aria-invalid={Boolean(drafts[line.id]) && !(line.id in counts)}
            className='ml-auto h-8 w-24 text-right tabular-nums'
          />
        );
      },
    }),
    col.display({
      id: 'diff',
      header: t('warehouse.stocktake.sheet.columns.diff'),
      meta: { type: 'number', label: t('warehouse.stocktake.sheet.columns.diff'), width: '100px', mobile: 'trailing' },
      cell: ({ row }) => (
        <NumberCell>
          {row.original.counted === null
            ? '—'
            : signed(row.original.counted - row.original.expected, formatNumber)}
        </NumberCell>
      ),
    }),
    col.display({
      id: 'state',
      header: t('warehouse.stocktake.sheet.columns.status'),
      meta: { type: 'status', label: t('warehouse.stocktake.sheet.columns.status'), width: '200px' },
      cell: ({ row }) => {
        return (
          <StatusCell>
            <StatusChip machine='stocktakeLine' status={stocktakeLineState(row.original)} />
          </StatusCell>
        );
      },
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => {
        const line = row.original;
        const state = stocktakeLineState(line);
        const actions: RowAction[] = [];
        if (!closed && state !== 'PENDING') {
          actions.push({
            label: t('warehouse.stocktake.sheet.recountLine'),
            icon: RefreshCw,
            onSelect: () => recountLines(line.id),
          });
        }
        if (!closed && state === 'RESERVED') {
          actions.push({
            label: t('warehouse.stocktake.sheet.moveReservation'),
            icon: ArrowLeftRight,
            onSelect: () =>
              moveReservation.mutate(
                { id: stocktake.id, lineId: line.id },
                {
                  onSuccess: () => {
                    setShortage(false);
                    toast.success(
                      t('warehouse.stocktake.sheet.reservationMoved', { order: line.reservedOrderNo })
                    );
                  },
                }
              ),
          });
        }
        return actions.length > 0 ? <ActionsCell actions={actions} /> : null;
      },
    }),
  ]);

  const banner =
    shortage && reservedLine ? (
      <Notice
        tone='danger'
        layout='banner'
        title={`${t('warehouse.errors.STOCKTAKE_SHORTAGE_RESERVED.title')} (409 STOCKTAKE_SHORTAGE_RESERVED)`}
      >
        {t('warehouse.stocktake.sheet.shortageReserved', {
          qty: formatNumber(reservedLine.expected - (reservedLine.counted ?? 0)),
          batch: reservedLine.batchNo,
          order: reservedLine.reservedOrderNo,
        })}
      </Notice>
    ) : lastError ? (
      <OperationErrorBanner error={lastError} />
    ) : stocktake.status === 'POSTED' ? (
      <Notice tone='success' layout='banner' icon={CircleCheck} title={t('warehouse.stocktake.sheet.postedBanner.title')}>
        {t('warehouse.stocktake.sheet.postedBanner.text')}
      </Notice>
    ) : stocktake.status === 'COUNTED' ? (
      needsRecount ? (
        <Notice tone='warning' layout='banner' title={t('warehouse.stocktake.sheet.countedBanner.title')}>
          {t('warehouse.stocktake.sheet.countedBanner.recount')}
        </Notice>
      ) : (
        <Notice tone='success' layout='banner' icon={CircleCheck} title={t('warehouse.stocktake.sheet.countedBanner.title')}>
          {t('warehouse.stocktake.sheet.countedBanner.text')}
        </Notice>
      )
    ) : null;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.stocktake.sheet.title', { number: stocktake.number }),
          status: <StatusChip machine='stocktake' status={stocktake.status} size='md' />,
          meta: t('warehouse.stocktake.sheet.meta', {
            warehouse: stocktake.warehouseCode,
            scope: stocktakeScope(stocktake, t, true, zones),
            count: stocktake.positions,
            counter: stocktake.counterName,
          }),
          actions: closed ? undefined : (
            <>
              <Button
                variant='outline'
                onClick={() => recountLines()}
                disabled={!canRecount}
                loading={recount.isPending}
              >
                <RefreshCw aria-hidden />
                {t('warehouse.stocktake.sheet.recount')}
              </Button>
              <Button variant='outline' onClick={saveCounts} disabled={!canSave} loading={save.isPending}>
                <Save aria-hidden />
                {t('warehouse.stocktake.sheet.save')}
              </Button>
              {counting && canCount ? (
                <Button variant='outline' onClick={addLineDialog.openDialog}>
                  <Plus aria-hidden />
                  {t('warehouse.stocktake.sheet.addLine')}
                </Button>
              ) : null}
              {canPost ? (
                <Button
                  onClick={postDialog.openDialog}
                  disabled={stocktake.status !== 'COUNTED' || needsRecount}
                  title={needsRecount ? t('warehouse.stocktake.sheet.countedBanner.recount') : undefined}
                >
                  <Check aria-hidden />
                  {t('warehouse.stocktake.sheet.approve')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={
          <div className='flex flex-col gap-6'>
            {banner}
            <div className='flex flex-col gap-2'>
              <div className='flex items-baseline justify-between gap-4'>
                <span id='stocktake-progress' className='type-caption text-muted-foreground'>
                  {t('warehouse.stocktake.sheet.progress')}
                </span>
                <span className='type-caption-strong text-foreground tabular-nums'>
                  {t('warehouse.stocktake.sheet.progressValue', {
                    done: formatNumber(counted),
                    total: formatNumber(stocktake.positions),
                  })}
                </span>
              </div>
              <Progress
                aria-labelledby='stocktake-progress'
                value={stocktake.positions > 0 ? (counted / stocktake.positions) * 100 : 0}
              />
            </div>
          </div>
        }
      >
        <StocktakeMixupPanel stocktake={stocktake} />
        <Section title={t('warehouse.stocktake.sheet.differences')}>
          <DataTable<StocktakeLine>
            label={t('warehouse.stocktake.sheet.differences')}
            columns={columns}
            data={linePage}
            getRowId={line => line.id}
            stickyHeader={false}
            empty={
              <p className='type-body px-4 py-6 text-center text-muted-foreground'>
                {t('warehouse.stocktake.sheet.archived')}
              </p>
            }
            footer={linePagination ? <DataPagination {...linePagination} /> : undefined}
          />
        </Section>
      </DetailPage>
      <AddStocktakeLineDialog
        stocktake={stocktake}
        open={addLineDialog.open && counting}
        onOpenChange={addLineDialog.onOpenChange}
      />
      <PostStocktakeDialog
        stocktake={stocktake}
        open={postDialog.open && stocktake.status === 'COUNTED'}
        onOpenChange={postDialog.onOpenChange}
        onShortageReserved={() => setShortage(true)}
      />
    </>
  );
}
