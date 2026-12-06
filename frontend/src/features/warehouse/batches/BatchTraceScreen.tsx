import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  Boxes,
  CircleAlert,
  Download,
  Info,
  Lock,
  MoveRight,
  Percent,
  Tag,
  TriangleAlert,
  Upload,
} from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useHasFeature } from '@/api/company';
import { useBatchQuery, type Batch, type BatchMovement } from '@/api/warehouse/batches';
import { useBatchTraceQuery, type BatchTraceNode } from '@/api/warehouse/ledger';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { BatchTraceGraph, type TraceNode } from '@/components/domain/warehouse/BatchTraceGraph';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { downloadCsv } from '@/lib/csv';
import {
  formatDate,
  formatDateTime,
  formatDayMonth,
  formatMoney,
  formatNumber,
  formatQuantity,
} from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { documentHref } from '../documents/doc-meta';
import { PrintLabelsDialog } from '../labels/PrintLabelsDialog';
import { MoveBatchDialog } from '../locations/MoveBatchDialog';
import { staticColumns } from '../shared/columns';

import { BatchStatusChip, orderHref, useCanSuperviseBatches } from './batch-model';
import { BlockBatchDialog } from './BlockBatchDialog';
import { RecallBatchDialog } from './RecallBatchDialog';

const col = createColumnHelper<BatchMovement>();
const signed = (value: number) =>
  `${value > 0 ? '+' : value < 0 ? '−' : ''}${formatNumber(Math.abs(value))}`;

/** SCR-304 Partia — śledzenie (84 SCR-304.01–.05, DLG-303, DLG-304; S1 BLOCKED, S2 CONSUMED). */
export function BatchTraceScreen({ batchId }: { batchId: string }) {
  const { t } = useTranslation();
  const query = useBatchQuery(batchId);
  const batch = query.data;

  const back = (
    <BackLink to='/supplier/inventory/stock'>{t('warehouse.batches.trace.back')}</BackLink>
  );

  if (!batch) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.batches.trace.title', { batch: batchId }) }}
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
  return <BatchTraceContent batch={batch} back={back} />;
}

function BatchTraceContent({ batch, back }: { batch: Batch; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const blockDialog = useUrlDialog('DLG-303');
  const recallDialog = useUrlDialog('DLG-304');
  const moveDialog = useUrlDialog('DLG-323');
  const labelsDialog = useUrlDialog('DLG-324');
  const canManageStructure = useCan('product.manage');
  const canPrintLabels = useCan('labels.print');
  const hasBinLocations = useHasFeature('BIN_LOCATIONS');
  const canMove = canManageStructure && hasBinLocations;
  const canSupervise = useCanSuperviseBatches();
  // Live mode: server trace FORWARD (note 34 §8) — reservations, WZ per order with shipments, MM chain.
  const trace = useBatchTraceQuery(batch.id);

  const issued = batch.received - batch.onHand;
  const outgoing = batch.movements.filter(m => m.quantity < 0);
  const openDocument = (number: string) =>
    void navigate({ to: '/supplier/inventory/documents/$docId', params: { docId: number } });

  const origin: TraceNode = {
    id: 'origin',
    kind: 'PZ',
    number: batch.receiptNo,
    caption: t('warehouse.batches.trace.node.receipt', { date: formatDayMonth(batch.receivedAt) }),
    onSelect: () => openDocument(batch.receiptNo),
  };
  const self: TraceNode = {
    id: 'batch',
    kind: 'batch',
    number: batch.batchNo,
    caption: t('warehouse.batches.trace.node.batch', { qty: formatQuantity(batch.received) }),
  };
  // Newest first, as in the Figma frame.
  const related: TraceNode[] = [...outgoing].reverse().map(m => ({
    id: m.id,
    kind: m.documentType === 'MM' ? 'MM' : 'WZ',
    number: m.documentNo,
    caption: `${formatQuantity(-m.quantity)} → ${m.targetShort}`,
    onSelect: () => openDocument(m.documentNo),
  }));

  const exportTrace = () => {
    toast.info(t('warehouse.batches.downloading'));
    downloadCsv(
      `slad-${batch.batchNo}.csv`,
      [
        t('warehouse.batches.trace.columns.date'),
        t('warehouse.batches.trace.columns.document'),
        t('warehouse.batches.trace.columns.target'),
        t('warehouse.batches.trace.columns.quantity'),
        t('warehouse.batches.trace.columns.balance'),
        t('warehouse.batches.trace.columns.unitCost'),
      ],
      batch.movements.map(m => [
        formatDateTime(m.at),
        m.documentNo,
        m.target,
        m.quantity,
        m.balanceAfter,
        m.unitCost,
      ])
    );
  };

  const columns: DataTableColumn<BatchMovement>[] = staticColumns([
    col.accessor('at', {
      header: t('warehouse.batches.trace.columns.date'),
      meta: {
        label: t('warehouse.batches.trace.columns.date'),
        width: '160px',
        mobile: 'subtitle',
      },
      cell: info => <TextCell>{formatDateTime(info.getValue())}</TextCell>,
    }),
    col.accessor('documentNo', {
      header: t('warehouse.batches.trace.columns.document'),
      meta: {
        label: t('warehouse.batches.trace.columns.document'),
        width: '210px',
        mobile: 'title',
      },
      cell: info => (
        <a
          href={documentHref(info.getValue())}
          onClick={e => {
            e.preventDefault();
            openDocument(info.getValue());
          }}
          className='type-mono block truncate text-foreground hover:text-primary hover:underline'
        >
          {info.getValue()}
        </a>
      ),
    }),
    col.accessor('target', {
      header: t('warehouse.batches.trace.columns.target'),
      meta: { label: t('warehouse.batches.trace.columns.target') },
      cell: ({ row }) =>
        row.original.orderNo ? (
          <span className='block truncate' title={row.original.target}>
            {/* SCR-304.02 → SCR-214 (Sprzedaż workspace). */}
            <a
              href={orderHref(row.original.orderNo)}
              className='hover:text-primary hover:underline'
            >
              {row.original.orderNo}
            </a>
            {row.original.buyerName ? ` · ${row.original.buyerName}` : ''}
          </span>
        ) : (
          <TextCell>{row.original.target}</TextCell>
        ),
    }),
    col.accessor('quantity', {
      header: t('warehouse.batches.trace.columns.quantity'),
      meta: {
        type: 'number',
        label: t('warehouse.batches.trace.columns.quantity'),
        width: '110px',
        mobile: 'trailing',
      },
      cell: info => <NumberCell>{signed(info.getValue())}</NumberCell>,
    }),
    col.accessor('balanceAfter', {
      header: t('warehouse.batches.trace.columns.balance'),
      meta: { type: 'number', label: t('warehouse.batches.trace.columns.balance'), width: '110px' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    col.accessor('unitCost', {
      header: t('warehouse.batches.trace.columns.unitCost'),
      meta: {
        type: 'number',
        label: t('warehouse.batches.trace.columns.unitCost'),
        width: '120px',
      },
      cell: info => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
    }),
  ]);

  const costNote = batch.pendingCostDelta
    ? t('warehouse.batches.trace.kpi.costPending', {
        delta: `${Number(batch.pendingCostDelta) >= 0 ? '+' : '−'}${formatMoney(
          batch.pendingCostDelta.replace(/^-/, '')
        )}`,
      })
    : batch.costCorrections
      ? t('warehouse.batches.trace.kpi.costCorrected', { count: batch.costCorrections })
      : t('warehouse.batches.trace.kpi.costFromReceipt');

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.batches.trace.title', { batch: batch.batchNo }),
          status: <BatchStatusChip batch={batch} size='md' detail />,
          subtitle: [
            batch.productName,
            batch.expiresAt
              ? t('warehouse.batches.trace.expires', { date: formatDate(batch.expiresAt) })
              : t('warehouse.batches.trace.noExpiry'),
            batch.warehouseCode,
            batch.warehouseName,
          ].join(' · '),
          actions: (
            <>
              {canPrintLabels ? (
                <Button variant='outline' onClick={labelsDialog.openDialog}>
                  <Tag aria-hidden />
                  {t('warehouse.labels.print')}
                </Button>
              ) : null}
              <Button variant='ghost' onClick={exportTrace}>
                <Download aria-hidden />
                {t('warehouse.batches.trace.export')}
              </Button>
              {canMove && batch.onHand > 0 ? (
                <Button variant='outline' onClick={moveDialog.openDialog}>
                  <MoveRight aria-hidden />
                  {t('warehouse.locations.move.action')}
                </Button>
              ) : null}
              {canSupervise ? (
                <>
                  <Button
                    variant='outline'
                    onClick={blockDialog.openDialog}
                    disabled={batch.onHand === 0 || batch.status === 'RECALLED'}
                  >
                    <Lock aria-hidden />
                    {t('warehouse.batches.actions.block')}
                  </Button>
                  <Button
                    variant='destructive'
                    onClick={recallDialog.openDialog}
                    disabled={batch.status === 'RECALLED'}
                  >
                    <TriangleAlert aria-hidden />
                    {t('warehouse.batches.trace.recall')}
                  </Button>
                </>
              ) : null}
            </>
          ),
        }}
        above={
          <>
            {batch.status === 'RECALLED' ? (
              <Alert tone='danger' layout='banner' data-state='RECALLED'>
                <TriangleAlert aria-hidden />
                <AlertTitle>{t('warehouse.batches.trace.recalled.title')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.batches.trace.recalled.description', {
                    reason: batch.recallReason ?? t('warehouse.batches.trace.blocked.noReason'),
                    date: batch.recalledAt ? formatDate(batch.recalledAt) : '—',
                  })}
                </AlertDescription>
              </Alert>
            ) : batch.status === 'BLOCKED' || batch.blocked > 0 ? (
              <Alert tone='warning' layout='banner' data-state='BLOCKED'>
                <CircleAlert aria-hidden />
                <AlertTitle>
                  {batch.blocked >= batch.onHand
                    ? t('warehouse.batches.trace.blocked.title')
                    : t('warehouse.batches.trace.blocked.partial', {
                        qty: formatQuantity(batch.blocked),
                      })}
                </AlertTitle>
                <AlertDescription>
                  {t('warehouse.batches.trace.blocked.description', {
                    reason: batch.blockReason ?? t('warehouse.batches.trace.blocked.noReason'),
                  })}
                </AlertDescription>
              </Alert>
            ) : null}
            {batch.status === 'CONSUMED' ? (
              <Alert tone='info' layout='banner' data-state='CONSUMED'>
                <Info aria-hidden />
                <AlertTitle>{t('warehouse.batches.trace.consumed.title')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.batches.trace.consumed.description')}
                </AlertDescription>
              </Alert>
            ) : null}
            <KpiGrid label={t('warehouse.batches.trace.kpi.label')}>
              <KpiCard
                label={t('warehouse.batches.trace.kpi.received')}
                icon={Download}
                value={formatQuantity(batch.received)}
                comparison={`${formatDate(batch.receivedAt)} · ${batch.receiptNo}`}
              />
              <KpiCard
                label={t('warehouse.batches.trace.kpi.issued')}
                icon={Upload}
                value={formatQuantity(issued)}
                comparison={t('warehouse.batches.trace.kpi.issuedNote', {
                  share: `${Math.round(batch.received ? (issued / batch.received) * 100 : 0)} %`,
                  count: outgoing.length,
                })}
              />
              <KpiCard
                label={t('warehouse.batches.trace.kpi.onHand')}
                icon={Boxes}
                value={formatQuantity(batch.onHand)}
                comparison={t('warehouse.batches.trace.kpi.location', {
                  location: batch.location,
                })}
              />
              <KpiCard
                label={t('warehouse.batches.trace.kpi.unitCost')}
                icon={Percent}
                value={formatMoney(batch.unitCost)}
                comparison={costNote}
              />
            </KpiGrid>
          </>
        }
      >
        <Section
          title={t('warehouse.batches.trace.graph.title')}
          description={t('warehouse.batches.trace.graph.hint')}
        >
          <div className='overflow-x-auto'>
            <BatchTraceGraph direction='forward' origin={origin} batch={self} related={related} />
          </div>
          {related.length === 0 ? (
            <p className='type-caption mt-3 text-muted-foreground'>
              {t('warehouse.batches.trace.graph.empty')}
            </p>
          ) : null}
        </Section>
        {trace.data ? <LiveTraceSection node={trace.data.batch} /> : null}
        <Section title={t('warehouse.batches.trace.movements')}>
          <DataTable
            label={t('warehouse.batches.trace.movements')}
            columns={columns}
            data={batch.movements}
            getRowId={m => m.id}
            stickyHeader={false}
          />
        </Section>
      </DetailPage>
      <BlockBatchDialog
        batch={batch}
        open={blockDialog.open}
        onOpenChange={blockDialog.onOpenChange}
      />
      <RecallBatchDialog
        batch={batch}
        open={recallDialog.open}
        onOpenChange={recallDialog.onOpenChange}
      />
      <MoveBatchDialog batch={batch} open={moveDialog.open} onOpenChange={moveDialog.onOpenChange} />
      <PrintLabelsDialog
        open={labelsDialog.open && canPrintLabels}
        onOpenChange={labelsDialog.onOpenChange}
        subject={{ kind: 'batches', items: [{ batchId: batch.id, name: batch.batchNo }] }}
      />
    </>
  );
}

/** Server-side forward trace of the batch (live mode). */
function LiveTraceSection({ node }: { node: BatchTraceNode }) {
  const { t } = useTranslation();
  const items = [
    ...node.reservations.map(r => ({
      id: `r-${r.reservationId}`,
      label: t('warehouse.batches.trace.live.reservation', { order: r.orderNo ?? r.orderId ?? '' }),
      value: formatQuantity(r.quantity),
    })),
    ...node.issues.map((i, n) => ({
      id: `i-${i.orderId ?? n}`,
      label: t('warehouse.batches.trace.live.issue', { wz: i.wzNumbers.join(', '), order: i.orderNo ?? i.buyerName ?? '' }),
      value: [
        formatQuantity(i.quantity),
        i.shipmentIds.length ? t('warehouse.batches.trace.live.shipments', { count: i.shipmentIds.length }) : null,
      ]
        .filter(Boolean)
        .join(' · '),
    })),
    ...node.transfers.map(tr => ({
      id: `t-${tr.documentNo}-${tr.batch?.batchId ?? tr.toWarehouseCode}`,
      label: t('warehouse.batches.trace.live.transfer', { doc: tr.documentNo, warehouse: tr.toWarehouseCode }),
      value: tr.truncated ? t('warehouse.batches.trace.live.truncated') : formatQuantity(tr.quantity),
    })),
  ];
  return (
    <Section title={t('warehouse.batches.trace.live.title')} description={t('warehouse.batches.trace.live.hint')}>
      {items.length ? (
        <KeyValueList items={items} />
      ) : (
        <p className='type-caption text-muted-foreground'>{t('warehouse.batches.trace.live.empty')}</p>
      )}
    </Section>
  );
}
