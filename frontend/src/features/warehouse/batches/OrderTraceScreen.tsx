import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowLeft, PackageSearch } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useBatchesQuery, type Batch, type BatchMovement } from '@/api/warehouse/batches';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell, TextCell } from '@/components/data/DataTableCells';
import { BatchTraceGraph, type TraceNode } from '@/components/domain/warehouse/BatchTraceGraph';
import { Section } from '@/components/layout/Section';
import { backLinkClass } from '@/features/supplier/common';
import { formatDate, formatQuantity } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { staticColumns } from '../shared/columns';

import { orderHref } from './batch-model';

interface TraceLine {
  id: string;
  batch: Batch;
  movement: BatchMovement;
}

const col = createColumnHelper<TraceLine>();
const dayMonth = (iso: string) => formatDate(iso).slice(0, 5);
const mono = 'type-mono block truncate text-foreground hover:text-primary hover:underline';

/** SCR-305 Śledzenie zamówienia wstecz (84 SCR-305.01 Partia → SCR-304, .02 Dokument PZ → SCR-310). */
export function OrderTraceScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  // TODO(api): GET /api/v1/orders/{id}/trace — fixture mode derives the trace from batch movements.
  const query = useBatchesQuery();

  const lines = React.useMemo<TraceLine[]>(
    () =>
      (query.data ?? []).flatMap(batch =>
        batch.movements
          .filter(m => m.orderNo === orderId && m.quantity < 0)
          .map(movement => ({ id: movement.id, batch, movement }))
      ),
    [query.data, orderId]
  );

  const back = (
    // SCR-214 Zamówienie sprzedaży lives in the Sprzedaż workspace.
    <a href={orderHref(orderId)} className={backLinkClass}>
      <ArrowLeft aria-hidden className='size-4' />
      {orderId}
    </a>
  );
  const title = t('warehouse.orderTrace.title');

  if (lines.length === 0) {
    return (
      <DetailPage
        header={{ eyebrow: back, title }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : {
                  type: 'empty',
                  icon: PackageSearch,
                  title: t('warehouse.orderTrace.empty.title'),
                  description: t('warehouse.orderTrace.empty.description', { order: orderId }),
                }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const first = lines[0]!;
  const products = new Set(lines.map(l => l.batch.productName)).size;
  const openBatch = (batchId: string) =>
    void navigate({ to: '/supplier/inventory/batches/$batchId', params: { batchId } });
  const openDocument = (docId: string) =>
    void navigate({ to: '/supplier/inventory/documents/$docId', params: { docId } });

  const origin: TraceNode = {
    id: 'order',
    kind: 'ZAM',
    number: orderId,
    caption: t('warehouse.orderTrace.node.order', { count: products }),
  };
  const issue: TraceNode = {
    id: 'issue',
    kind: 'WZ',
    number: first.movement.documentNo,
    caption: t('warehouse.orderTrace.node.issue', { date: dayMonth(first.movement.at) }),
    onSelect: () => openDocument(first.movement.documentNo),
  };
  const receipts = [...new Map(lines.map(l => [l.batch.receiptNo, l.batch])).values()];
  const related: TraceNode[] = [
    ...lines.map<TraceNode>(l => ({
      id: `batch-${l.id}`,
      kind: 'batch',
      number: l.batch.batchNo,
      caption: `${formatQuantity(-l.movement.quantity)} · ${l.batch.productName}`,
      onSelect: () => openBatch(l.batch.id),
    })),
    ...receipts.map<TraceNode>(b => ({
      id: `pz-${b.receiptNo}`,
      kind: 'PZ',
      number: b.receiptNo,
      caption: t('warehouse.orderTrace.node.receipt', { date: dayMonth(b.receivedAt) }),
      onSelect: () => openDocument(b.receiptNo),
    })),
  ];

  const columns: DataTableColumn<TraceLine>[] = staticColumns([
    col.accessor(l => l.batch.productName, {
      id: 'product',
      header: t('warehouse.orderTrace.columns.line'),
      meta: { label: t('warehouse.orderTrace.columns.line'), mobile: 'title' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    col.accessor(l => -l.movement.quantity, {
      id: 'quantity',
      header: t('warehouse.orderTrace.columns.quantity'),
      meta: {
        type: 'number',
        label: t('warehouse.orderTrace.columns.quantity'),
        width: '110px',
        mobile: 'trailing',
      },
      cell: info => <NumberCell>{formatQuantity(info.getValue())}</NumberCell>,
    }),
    col.accessor(l => l.batch.batchNo, {
      id: 'batch',
      header: t('warehouse.orderTrace.columns.batch'),
      meta: { label: t('warehouse.orderTrace.columns.batch'), width: '130px', mobile: 'subtitle' },
      cell: ({ row }) => (
        <Link
          to='/supplier/inventory/batches/$batchId'
          params={{ batchId: row.original.batch.id }}
          className={mono}
        >
          {row.original.batch.batchNo}
        </Link>
      ),
    }),
    col.accessor(l => l.batch.receiptNo, {
      id: 'receipt',
      header: t('warehouse.orderTrace.columns.receipt'),
      meta: { label: t('warehouse.orderTrace.columns.receipt'), width: '210px' },
      cell: ({ row }) => (
        <Link
          to='/supplier/inventory/documents/$docId'
          params={{ docId: row.original.batch.receiptNo }}
          className={mono}
        >
          {row.original.batch.receiptNo}
        </Link>
      ),
    }),
    col.accessor(l => l.batch.supplierName, {
      id: 'supplier',
      header: t('warehouse.orderTrace.columns.supplier'),
      meta: { label: t('warehouse.orderTrace.columns.supplier'), width: '220px' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
  ]);

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title,
        subtitle: [
          orderId,
          first.movement.buyerName,
          t('warehouse.orderTrace.lines', { count: products }),
        ]
          .filter(Boolean)
          .join(' · '),
      }}
    >
      <Section title={t('warehouse.orderTrace.graph')}>
        <div className='overflow-x-auto'>
          <BatchTraceGraph direction='backward' origin={origin} batch={issue} related={related} />
        </div>
      </Section>
      <Section title={t('warehouse.orderTrace.table')}>
        <DataTable
          label={t('warehouse.orderTrace.table')}
          columns={columns}
          data={lines}
          getRowId={l => l.id}
          stickyHeader={false}
        />
      </Section>
    </DetailPage>
  );
}
