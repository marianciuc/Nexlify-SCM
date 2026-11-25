import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Banknote, Layers, Percent, ShieldOff, TrendingUp, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { profitOf } from '@/api/orders/sales-fixtures';
import { useSalesOrderQuery } from '@/api/orders/sales-queries';
import type { ProfitRow } from '@/api/orders/sales-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatMoney, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';

import { backLinkClass, InfoNote, Notice } from '../common';
import { pct, useCanSeeMoney } from '../common/sales';

type Row = ProfitRow & { total?: boolean };

/** SCR-223 Rentowność zamówienia. 84: .01 Partia → SCR-304, .02 Wróć do zamówienia → SCR-214. */
export function OrderProfitScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const money = useCanSeeMoney();
  const query = useSalesOrderQuery(orderId);
  const order = query.data;
  const back = (
    <Link to='/supplier/orders/$orderId' params={{ orderId }} className={backLinkClass}>
      <ArrowLeft aria-hidden className='size-4' />
      {t('supplier.sales.orderProfit.back')}
    </Link>
  );

  const columns = React.useMemo<DataTableColumn<Row>[]>(
    () => [
      {
        id: 'line',
        header: t('supplier.sales.orderProfit.table.line'),
        meta: { label: t('supplier.sales.orderProfit.table.line'), mobile: 'title' },
        cell: ({ row }) =>
          row.original.total ? (
            <span className='type-body-strong'>{t('supplier.sales.orderProfit.table.total')}</span>
          ) : (
            <span className='flex min-w-0 flex-col'>
              <span className='truncate' title={row.original.productName}>
                {row.original.productName}
              </span>
              <Link
                to='/supplier/inventory/batches/$batchId'
                params={{ batchId: row.original.batch }}
                onClick={(e) => e.stopPropagation()}
                className={cn('type-mono w-fit text-primary hover:underline', row.original.adjusted && 'text-status-warning-fg')}
              >
                {row.original.batch}
              </Link>
            </span>
          ),
      },
      { id: 'qty', header: t('supplier.sales.orderProfit.table.quantity'), meta: { label: t('supplier.sales.orderProfit.table.quantity'), type: 'number', width: '96px' }, cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit) },
      { id: 'revenue', header: t('supplier.sales.orderProfit.table.revenue'), meta: { label: t('supplier.sales.orderProfit.table.revenue'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.revenue) },
      {
        id: 'unitCost',
        header: t('supplier.sales.orderProfit.table.unitCost'),
        meta: { label: t('supplier.sales.orderProfit.table.unitCost'), type: 'number', width: '110px' },
        cell: ({ row }) => (row.original.total ? EMPTY_VALUE : formatMoney(row.original.unitCost)),
      },
      { id: 'cogs', header: t('supplier.sales.orderProfit.table.cogs'), meta: { label: t('supplier.sales.orderProfit.table.cogs'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.cogs) },
      { id: 'commission', header: t('supplier.sales.orderProfit.table.commission'), meta: { label: t('supplier.sales.orderProfit.table.commission'), type: 'number', width: '110px' }, cell: ({ row }) => formatMoney(row.original.commission) },
      {
        id: 'profit',
        header: t('supplier.sales.orderProfit.table.profit'),
        meta: { label: t('supplier.sales.orderProfit.table.profit'), type: 'number', width: '120px', mobile: 'trailing' },
        cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.profit)}</span>,
      },
    ],
    [t],
  );

  if (!order || !money) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('supplier.sales.orderProfit.title', { order: decodeURIComponent(orderId) }) }}
        state={
          !money
            ? { type: 'noPermission', requiredRole: t('supplier.sales.profit.noFinance.role'), icon: ShieldOff }
            : query.isError
              ? {
                  type: notFound ? 'notFound' : 'error',
                  title: notFound ? t('supplier.sales.orderDetail.notFound') : undefined,
                  onRetry: notFound ? undefined : () => void query.refetch(),
                  onBack: () => void navigate({ to: '/supplier/profit' }),
                }
              : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const profit = profitOf(order);
  const adj = order.costAdjustment;
  const rows: Row[] = [
    ...profit.rows,
    {
      key: 'total',
      total: true,
      productName: '',
      batch: '',
      quantity: profit.quantity,
      unit: order.lines[0]?.unit ?? 'szt.',
      revenue: profit.revenue,
      unitCost: '',
      cogs: profit.cogs,
      commission: profit.commission,
      profit: profit.profit,
      adjusted: false,
    },
  ];

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: t('supplier.sales.orderProfit.title', { order: order.number }),
        status: adj ? <StatusChip size='md' tone='warning' icon={Percent} label={t('supplier.sales.orderProfit.adjustedChip')} /> : undefined,
        meta: t('supplier.sales.orderProfit.meta', { buyer: order.buyer.name }),
      }}
      above={
        <KpiGrid label={t('supplier.sales.orderProfit.kpi.label')}>
          <KpiCard
            label={t('supplier.sales.orderProfit.kpi.revenue')}
            icon={Banknote}
            value={formatMoney(profit.revenue)}
            delta={{ value: '', direction: 'up' }}
            comparison={t('supplier.sales.orderProfit.kpi.lines', { count: order.lines.length })}
          />
          <KpiCard
            label={t('supplier.sales.orderProfit.kpi.cogs')}
            icon={Layers}
            value={formatMoney(profit.cogs)}
            delta={adj ? { value: `+${formatMoney(adj.orderDelta)}`, direction: 'down' } : { value: '', direction: 'up' }}
            comparison={adj ? t('supplier.sales.orderProfit.kpi.afterPzk', { doc: adj.document.split('/').pop() }) : t('supplier.sales.orderProfit.kpi.fromBatches')}
          />
          <KpiCard
            label={t('supplier.sales.orderProfit.kpi.commission')}
            icon={Percent}
            value={formatMoney(profit.commission)}
            delta={{ value: '', direction: 'up', positive: true }}
            comparison={t('supplier.sales.orderProfit.kpi.commissionHint', { pct: order.commissionPct })}
          />
          <KpiCard
            label={t('supplier.sales.orderProfit.kpi.profit')}
            icon={TrendingUp}
            value={formatMoney(profit.profit)}
            delta={adj ? { value: pct(profit.marginPct), direction: 'down' } : { value: pct(profit.marginPct), direction: 'up' }}
            comparison={
              profit.marginBeforeAdjustmentPct !== null
                ? t('supplier.sales.orderProfit.kpi.marginWas', { was: pct(profit.marginBeforeAdjustmentPct) })
                : t('supplier.sales.orderProfit.kpi.margin')
            }
          />
        </KpiGrid>
      }
    >
      <Section title={t('supplier.sales.orderProfit.table.title')} description={t('supplier.sales.orderProfit.table.description')} contentClassName='pt-3'>
        <DataTable label={t('supplier.sales.orderProfit.table.title')} columns={columns} data={rows} getRowId={(r) => r.key} density='compact' />
      </Section>
      {adj ? (
        <Notice tone='warning' title={t('supplier.sales.orderProfit.adjusted.title', { doc: adj.document })}>
          {t('supplier.sales.orderProfit.adjusted.text', {
            receipt: adj.receipt,
            batch: adj.batch,
            unit: `${adj.unitDelta.replace('.', ',')}\u00a0zł`,
            delta: formatMoney(adj.orderDelta),
          })}
        </Notice>
      ) : null}
      <InfoNote icon={Truck}>{t('supplier.sales.orderProfit.delivery', { amount: formatMoney(order.deliveryNet) })}</InfoNote>
    </DetailPage>
  );
}
