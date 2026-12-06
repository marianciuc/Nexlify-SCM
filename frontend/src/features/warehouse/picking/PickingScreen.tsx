import { createColumnHelper } from '@tanstack/react-table';
import {
  CircleCheck,
  PackageCheck,
  Plus,
  Printer,
  Replace,
  ScanBarcode,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useCreateHandlingUnitMutation,
  useFulfillmentOrdersQuery,
  type FulfillmentOrder,
  type HandlingUnit,
  type PickLine,
} from '@/api/warehouse';
import { usePickListQuery, useStockDocumentPdf } from '@/api/warehouse/ledger';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
} from '@/components/data/DataTableCells';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import { formatCountdown, formatDate, formatNumber, formatTime } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { deliveryLabel } from '../fulfillment/fulfillment-model';
import { staticColumns } from '../shared/columns';
import { DocumentListItem } from '../shared/DocumentListItem';
import { useWarehouseError } from '../shared/errors';
import { cutoffInfo, useNow } from '../shared/time';

import { ChangeBatchDialog } from './ChangeBatchDialog';
import { ConfirmReadyDialog } from './ConfirmReadyDialog';
import { orderTotals } from './picking-model';
import { PickScanDialog } from './PickScanDialog';

type PreviewDoc = 'pickList' | 'labels' | 'wz' | 'packingList';

const lineCol = createColumnHelper<PickLine>();
const unitCol = createColumnHelper<HandlingUnit>();

/** SCR-317 Kompletacja zamówienia (84 SCR-317.01–.06, DLG-313, DLG-314, DLG-010, DLG-207). */
export function PickingScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const query = useFulfillmentOrdersQuery();
  const order = query.data?.find(o => o.id === orderId);

  const back = (
    <BackLink to='/supplier/orders' search={{ view: 'fulfillment' }} variant='link'>
      {t('warehouse.picking.back')}
    </BackLink>
  );

  if (!order) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.picking.title', { number: orderId }) }}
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
  return <PickingContent order={order} back={back} />;
}

function PickingContent({ order, back }: { order: FulfillmentOrder; back: React.ReactNode }) {
  const { t } = useTranslation();
  const now = useNow();
  const readyDialog = useUrlDialog('DLG-314');
  const [scanOpen, setScanOpen] = React.useState(false);
  const [batchLineId, setBatchLineId] = React.useState<string | null>(null);
  const [preview, setPreview] = React.useState<PreviewDoc | null>(null);
  // Live mode (note 34 §9): server pick list sorted along the walking path, and the posted WZ as a real PDF.
  const pickList = usePickListQuery(preview === 'pickList' ? order.id : null);
  const wzPdf = useStockDocumentPdf(preview === 'wz' && order.wzStatus === 'POSTED' ? order.wzNumber : null);
  const createUnit = useCreateHandlingUnitMutation();
  const toError = useWarehouseError();

  const totals = orderTotals(order);
  const ready = order.status === 'READY_FOR_PLANNING';
  const cutoff = cutoffInfo(order.cutoffAt, now);
  const readyBlocker = ready
    ? null
    : totals.pendingLines > 0
      ? t('warehouse.picking.readyBlocked.lines', { count: totals.pendingLines })
      : order.units.length === 0
        ? t('warehouse.picking.readyBlocked.units')
        : null;

  const cutoffText =
    cutoff.kind === 'today'
      ? t('warehouse.picking.summary.cutoffToday', {
          countdown: formatCountdown(cutoff.remainingMs, { prefix: false }),
        })
      : cutoff.kind === 'passed'
        ? t('warehouse.picking.summary.cutoffPassed')
        : `${formatDate(order.cutoffAt)} ${formatTime(order.cutoffAt)}`;

  const lineColumns: DataTableColumn<PickLine>[] = staticColumns([
    lineCol.accessor('productName', {
      header: t('warehouse.picking.columns.product'),
      meta: {
        label: t('warehouse.picking.columns.product'),
        mobile: 'title',
        cellClassName: 'max-w-0 w-full',
      },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    lineCol.accessor('batchNo', {
      header: t('warehouse.picking.columns.batch'),
      meta: { type: 'mono', label: t('warehouse.picking.columns.batch'), mobile: 'subtitle' },
      cell: ({ row }) => (
        <MonoCell>
          {row.original.batchNo}
          {!row.original.fefo ? (
            <span className='type-caption ml-1.5 font-sans text-status-warning-fg'>
              {t('warehouse.picking.notFefo')}
            </span>
          ) : null}
        </MonoCell>
      ),
    }),
    lineCol.accessor('location', {
      header: t('warehouse.picking.columns.location'),
      meta: { type: 'mono', label: t('warehouse.picking.columns.location') },
    }),
    lineCol.accessor('quantity', {
      header: t('warehouse.picking.columns.toPick'),
      meta: { type: 'number', label: t('warehouse.picking.columns.toPick') },
      cell: info => (
        <NumberCell>{`${formatNumber(info.getValue())} ${t('warehouse.common.pcs')}`}</NumberCell>
      ),
    }),
    lineCol.accessor('picked', {
      header: t('warehouse.picking.columns.picked'),
      meta: { type: 'number', label: t('warehouse.picking.columns.picked') },
      cell: info => (
        <NumberCell className='font-medium'>{`${formatNumber(info.getValue())} ${t('warehouse.common.pcs')}`}</NumberCell>
      ),
    }),
    lineCol.accessor('status', {
      header: t('warehouse.picking.columns.status'),
      meta: { type: 'status', label: t('warehouse.picking.columns.status'), mobile: 'trailing' },
      cell: info => (
        <StatusCell>
          <StatusChip
            tone={
              info.getValue() === 'PICKED'
                ? 'success'
                : info.getValue() === 'PARTIAL'
                  ? 'warning'
                  : 'neutral'
            }
            label={t(`warehouse.picking.lineStatus.${info.getValue()}`)}
          />
        </StatusCell>
      ),
    }),
    lineCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '52px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            {
              label: t('warehouse.picking.changeBatch'),
              icon: Replace,
              disabled: ready || row.original.status === 'PICKED',
              onSelect: () => setBatchLineId(row.original.id),
            },
          ]}
        />
      ),
    }),
  ]);

  const unitColumns: DataTableColumn<HandlingUnit>[] = staticColumns([
    unitCol.accessor('sscc', {
      header: t('warehouse.picking.unitColumns.sscc'),
      meta: {
        type: 'mono',
        label: t('warehouse.picking.unitColumns.sscc'),
        mobile: 'title',
        width: '200px',
      },
      cell: info => <MonoCell className='truncate'>{info.getValue()}</MonoCell>,
    }),
    unitCol.accessor('type', {
      header: t('warehouse.picking.unitColumns.type'),
      meta: { label: t('warehouse.picking.unitColumns.type') },
      cell: info => t(`warehouse.picking.unitType.${info.getValue()}`),
    }),
    unitCol.accessor('contents', {
      header: t('warehouse.picking.unitColumns.contents'),
      meta: {
        label: t('warehouse.picking.unitColumns.contents'),
        mobile: 'subtitle',
        cellClassName: 'max-w-0 w-full',
      },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    unitCol.accessor('weightKg', {
      header: t('warehouse.picking.unitColumns.weight'),
      meta: {
        type: 'number',
        label: t('warehouse.picking.unitColumns.weight'),
        mobile: 'trailing',
      },
      cell: info => (
        <NumberCell>
          {t('warehouse.common.kg', { value: formatNumber(info.getValue()) })}
        </NumberCell>
      ),
    }),
    unitCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '52px', mobile: 'hidden' },
      cell: () => (
        <ActionsCell
          actions={[
            {
              label: t('warehouse.picking.printLabel'),
              icon: Printer,
              onSelect: () => setPreview('labels'),
            },
          ]}
        />
      ),
    }),
  ]);

  const readyButton = (
    <Button onClick={readyDialog.openDialog} disabled={Boolean(readyBlocker) || ready}>
      <PackageCheck aria-hidden />
      {t('warehouse.picking.ready')}
    </Button>
  );

  const previewMeta: Record<PreviewDoc, { number: string; type: string }> = {
    pickList: { number: order.orderNumber, type: t('warehouse.documents.pickList') },
    labels: {
      number: order.units[0]?.sscc ?? order.orderNumber,
      type: t('warehouse.documents.labels'),
    },
    wz: { number: order.wzNumber, type: t('warehouse.documents.wz') },
    packingList: {
      number: `LP/${order.orderNumber.slice(4)}`,
      type: t('warehouse.documents.packingList'),
    },
  };

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.picking.title', { number: order.orderNumber }),
          status: ready ? (
            <StatusChip machine='shipment' status='READY_FOR_PLANNING' size='md' />
          ) : order.status === 'IN_PROCESSING' ? (
            <StatusChip
              machine='order'
              status='IN_PROCESSING'
              label={t('warehouse.picking.statusPicking')}
              size='md'
            />
          ) : (
            <StatusChip machine='order' status='PAID' size='md' />
          ),
          meta: t('warehouse.picking.meta', {
            buyer: order.buyerName,
            window: deliveryLabel(order.deliveryStart, order.deliveryEnd),
          }),
          actions: (
            <>
              <Button variant='outline' onClick={() => setPreview('pickList')}>
                <Printer aria-hidden />
                {t('warehouse.picking.printList')}
              </Button>
              {readyBlocker ? (
                <Tooltip>
                  <TooltipTrigger asChild>
                    <span tabIndex={0}>{readyButton}</span>
                  </TooltipTrigger>
                  <TooltipContent>{readyBlocker}</TooltipContent>
                </Tooltip>
              ) : (
                readyButton
              )}
            </>
          ),
        }}
        above={
          ready ? (
            <Alert tone='success' layout='banner'>
              <CircleCheck aria-hidden />
              <AlertTitle>{t('warehouse.picking.readyBanner.title')}</AlertTitle>
              <AlertDescription>{t('warehouse.picking.readyBanner.description')}</AlertDescription>
            </Alert>
          ) : totals.shortLine ? (
            <Alert tone='warning' layout='banner'>
              <TriangleAlert aria-hidden />
              <AlertTitle>{t('warehouse.picking.partialBanner.title')}</AlertTitle>
              <AlertDescription>
                {t('warehouse.picking.partialBanner.description', {
                  done: totals.linesDone,
                  total: totals.linesTotal,
                  qty: formatNumber(totals.shortLine.missing),
                  product: totals.shortLine.productName,
                })}
              </AlertDescription>
            </Alert>
          ) : undefined
        }
        asideLabel={t('warehouse.picking.summary.title')}
        aside={
          <>
            <Section title={t('warehouse.picking.summary.title')}>
              <KeyValueList
                items={[
                  {
                    label: t('warehouse.picking.summary.lines'),
                    value: t('warehouse.picking.summary.linesValue', {
                      done: totals.linesDone,
                      total: totals.linesTotal,
                    }),
                  },
                  {
                    label: t('warehouse.picking.summary.units'),
                    value: order.units.length
                      ? t('warehouse.common.eurPallets', { count: order.units.length })
                      : '—',
                  },
                  {
                    label: t('warehouse.picking.summary.weight'),
                    value: t('warehouse.common.kg', { value: formatNumber(totals.weightKg) }),
                  },
                  {
                    label: t('warehouse.picking.summary.palletPlaces'),
                    value: formatNumber(totals.palletPlaces),
                  },
                  { label: t('warehouse.picking.summary.cutoff'), value: cutoffText },
                ]}
              />
              <div className='mt-3 flex flex-col gap-1.5'>
                <div className='type-caption flex justify-between text-muted-foreground'>
                  <span id='picking-progress'>{t('warehouse.picking.summary.progress')}</span>
                  <span className='tabular-nums text-foreground'>{totals.percent} %</span>
                </div>
                <Progress value={totals.percent} aria-labelledby='picking-progress' />
              </div>
            </Section>
            <Section title={t('warehouse.picking.documents.title')}>
              <ul className='flex flex-col'>
                <DocumentListItem
                  mono
                  title={order.wzNumber}
                  caption={t(
                    order.wzStatus === 'POSTED'
                      ? 'warehouse.picking.documents.wzPosted'
                      : 'warehouse.picking.documents.wzDraft'
                  )}
                  chip={<StatusChip machine='warehouseDocument' status={order.wzStatus} />}
                  onOpen={() => setPreview('wz')}
                />
                <DocumentListItem
                  title={t('warehouse.documents.packingList')}
                  caption={t('warehouse.picking.documents.packingCaption', { count: 2 })}
                  onOpen={() => setPreview('packingList')}
                />
              </ul>
            </Section>
          </>
        }
      >
        <Section
          title={t('warehouse.picking.list.title')}
          actions={
            <Button variant='outline' onClick={() => setScanOpen(true)} disabled={ready}>
              <ScanBarcode aria-hidden />
              {t('warehouse.picking.list.scan')}
            </Button>
          }
        >
          <DataTable<PickLine>
            label={t('warehouse.picking.list.title')}
            columns={lineColumns}
            data={order.lines}
            getRowId={l => l.id}
          />
        </Section>
        <Section
          title={t('warehouse.picking.units.title')}
          actions={
            <>
              <Button
                variant='outline'
                disabled={ready || createUnit.isPending || order.lines.every(l => l.picked === 0)}
                onClick={() =>
                  createUnit.mutate(
                    { orderId: order.id },
                    {
                      onSuccess: updated =>
                        toast.success(
                          t('warehouse.picking.units.created', {
                            sscc: updated.units[updated.units.length - 1]?.sscc,
                          })
                        ),
                      onError: error => {
                        const text = toError(error);
                        if (text) toast.error(text.title, { description: text.description });
                      },
                    }
                  )
                }
              >
                <Plus aria-hidden />
                {t('warehouse.picking.units.create')}
              </Button>
              <Button
                variant='ghost'
                disabled={order.units.length === 0}
                onClick={() => setPreview('labels')}
              >
                <Printer aria-hidden />
                {t('warehouse.picking.units.printLabels')}
              </Button>
            </>
          }
        >
          <DataTable<HandlingUnit>
            label={t('warehouse.picking.units.title')}
            columns={unitColumns}
            data={order.units}
            getRowId={u => u.sscc}
            empty={
              <p className='type-body px-4 py-6 text-center text-muted-foreground'>
                {t('warehouse.picking.units.empty')}
              </p>
            }
          />
        </Section>
      </DetailPage>

      <PickScanDialog order={order} open={scanOpen} onOpenChange={setScanOpen} />
      <ChangeBatchDialog
        orderId={order.id}
        line={order.lines.find(l => l.id === batchLineId) ?? null}
        open={batchLineId !== null}
        onOpenChange={open => !open && setBatchLineId(null)}
      />
      <ConfirmReadyDialog
        order={order}
        open={readyDialog.open}
        onOpenChange={readyDialog.onOpenChange}
      />
      <PdfViewerDialog
        open={preview !== null}
        onOpenChange={open => !open && setPreview(null)}
        documentNumber={preview ? previewMeta[preview].number : ''}
        documentType={preview ? previewMeta[preview].type : ''}
        date={formatDate(now)}
        src={preview === 'wz' ? wzPdf.src : undefined}
        loading={preview === 'wz' ? wzPdf.loading : undefined}
        error={preview === 'wz' ? wzPdf.error : undefined}
      >
        {preview === 'pickList' && pickList.data ? (
          <KeyValueList
            items={pickList.data.lines.map(l => ({
              id: l.lineId,
              label: `${l.location} · ${l.batchNo}${l.expiresAt ? ` · ${formatDate(l.expiresAt)}` : ''}`,
              value: `${l.productName} × ${formatNumber(l.remaining)}`,
            }))}
          />
        ) : preview === 'pickList' ? (
          <KeyValueList
            items={order.lines.map(l => ({
              id: l.id,
              label: `${l.location} · ${l.batchNo}`,
              value: `${l.productName} × ${formatNumber(l.quantity)}`,
            }))}
          />
        ) : (
          <KeyValueList
            items={(order.units.length ? order.units : []).map(u => ({
              id: u.sscc,
              label: u.sscc,
              value: u.contents,
            }))}
          />
        )}
      </PdfViewerDialog>
    </>
  );
}
