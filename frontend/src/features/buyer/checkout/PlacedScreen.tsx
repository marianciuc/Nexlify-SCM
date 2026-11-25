import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowLeft, CreditCard, Eye, Package, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { gross23, sumMoney } from '@/api/catalog/offers-pricing';
import { useCheckoutGroupQuery, usePurchaseOrdersQuery } from '@/api/orders/purchase-queries';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { formatWindowDay } from '@/components/domain/orders/DeliveryWindowOption';
import { Notice } from '@/components/feedback/Notice';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { DocumentNumber } from '@/components/money/DocumentNumber';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatDateTime, formatMoney, formatTime } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';

import { PayOrderDialog } from '../payment/PayOrderDialog';
import { TotalsList } from '../shared/TotalsList';

const columnHelper = createColumnHelper<PurchaseOrder>();
const PAYABLE = new Set(['RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED']);

export const orderWindowLabel = (order: Pick<PurchaseOrder, 'window'>) =>
  `${formatWindowDay(order.window.start)}, ${formatTime(order.window.start).replace(/:00$/, '')}–${formatTime(order.window.end).replace(/:00$/, '')}`;

/** SCR-106 Zamówienia złożone (84 SCR-106.01–03): one order per seller, live SUBMITTED → RESERVED, pay now. */
export function PlacedScreen({ groupId }: { groupId?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const all = usePurchaseOrdersQuery();
  // Without `?group=` (direct visit): the most recent checkout.
  const latestGroup = React.useMemo(
    () => [...(all.data ?? [])].sort((a, b) => b.placedAt.localeCompare(a.placedAt))[0]?.checkoutGroupId,
    [all.data]
  );
  const effectiveGroup = groupId ?? latestGroup ?? '';
  const group = useCheckoutGroupQuery(effectiveGroup);
  const pay = useUrlDialog('DLG-108');
  const [payOrderId, setPayOrderId] = React.useState<string | null>(null);

  const orders = group.data ?? [];
  const payable = orders.filter((o) => PAYABLE.has(o.status) && !o.riskReview);
  const payOrder = orders.find((o) => o.id === payOrderId) ?? payable[0] ?? null;
  const openPay = (order?: PurchaseOrder) => {
    setPayOrderId(order?.id ?? null);
    pay.openDialog();
  };

  const columns = React.useMemo<DataTableColumn<PurchaseOrder>[]>(
    () => [
      columnHelper.accessor('number', {
        header: t('buyer.placed.table.order'),
        meta: { type: 'mono', label: t('buyer.placed.table.order'), mobile: 'title' },
        cell: (info) => <DocumentNumber value={info.getValue()} copy={false} />,
      }),
      columnHelper.accessor((o) => o.seller.name, {
        id: 'seller',
        header: t('buyer.placed.table.seller'),
        meta: { label: t('buyer.placed.table.seller'), mobile: 'subtitle' },
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
      }),
      columnHelper.accessor((o) => o.lines.length, {
        id: 'lines',
        header: t('buyer.placed.table.lines'),
        meta: { type: 'number', align: 'left', label: t('buyer.placed.table.lines') },
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
      }),
      columnHelper.accessor('status', {
        header: t('buyer.placed.table.status'),
        meta: { type: 'status', label: t('buyer.placed.table.status') },
        cell: ({ row }) => (
          <StatusCell>
            <StatusChip machine='order' status={row.original.riskReview ? 'RISK_REVIEW' : row.original.status} />
          </StatusCell>
        ),
      }),
      columnHelper.display({
        id: 'window',
        header: t('buyer.placed.table.delivery'),
        meta: { label: t('buyer.placed.table.delivery') },
        cell: ({ row }) => <TextCell>{orderWindowLabel(row.original)}</TextCell>,
      }),
      columnHelper.accessor('totalGross', {
        header: t('buyer.placed.table.due'),
        meta: { type: 'number', label: t('buyer.placed.table.due'), mobile: 'trailing' },
        cell: (info) => <NumberCell className='font-semibold'>{formatMoney(info.getValue())}</NumberCell>,
      }),
      columnHelper.display({
        id: 'actions',
        header: '',
        meta: { type: 'actions', mobile: 'hidden', width: '56px' },
        cell: ({ row }) => (
          <ActionsCell
            label={row.original.number}
            actions={[
              {
                label: t('buyer.placed.open'),
                icon: Eye,
                onSelect: () => void navigate({ to: '/buyer/orders/$orderId', params: { orderId: row.original.id } }),
              },
              {
                label: t('buyer.placed.payOne'),
                icon: CreditCard,
                disabled: !PAYABLE.has(row.original.status) || row.original.riskReview,
                onSelect: () => openPay(row.original),
              },
            ]}
          />
        ),
      }),
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, navigate]
  );

  const header = (
    <PageHeader
      type='list'
      title={t('buyer.placed.title')}
      subtitle={t('buyer.placed.subtitle', { count: orders.length })}
      actions={
        <Link to='/buyer/catalog' className={buttonVariants({ variant: 'ghost' })}>
          <ArrowLeft aria-hidden />
          {t('buyer.placed.backToCatalog')}
        </Link>
      }
    />
  );

  if (group.isError || all.isError) {
    return (
      <div className='flex flex-col gap-6'>
        {header}
        <StateFrame type='error' onRetry={() => void group.refetch()} />
      </div>
    );
  }
  if (all.isPending || (effectiveGroup && group.isPending)) {
    return (
      <div className='flex flex-col gap-6'>
        {header}
        <StateFrame type='loading' loadingPreset='row' loadingCount={3} />
      </div>
    );
  }
  if (!orders.length) {
    return (
      <div className='flex flex-col gap-6'>
        {header}
        <StateFrame
          type='empty'
          title={t('buyer.placed.empty.title')}
          description={t('buyer.placed.empty.description')}
          actions={
            <Link to='/buyer/catalog' className={buttonVariants()}>
              {t('buyer.basket.empty.cta')}
            </Link>
          }
        />
      </div>
    );
  }

  const active = orders.filter((o) => !o.status.startsWith('CANCELLED'));
  const goodsGross = sumMoney(active.map((o) => gross23(o.goodsNet)));
  const deliveryGross = sumMoney(active.map((o) => gross23(o.deliveryNet)));
  const totalGross = sumMoney(active.map((o) => o.totalGross));
  const deadline = active.reduce((min, o) => (o.paymentDueAt < min ? o.paymentDueAt : min), active[0]?.paymentDueAt ?? new Date().toISOString());
  const submitted = orders.some((o) => o.status === 'SUBMITTED' && !o.riskReview);
  const risk = orders.find((o) => o.riskReview);
  const outOfStock = orders.find((o) => o.status === 'CANCELLED_OUT_OF_STOCK');

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      {header}
      {risk ? (
        <Notice align='center' tone='info' title={t('buyer.placed.risk.title')} description={t('buyer.placed.risk.description', { order: risk.number })} />
      ) : outOfStock ? (
        <Notice align='center'
          tone='warning'
          title={t('buyer.placed.outOfStock.title')}
          description={t('buyer.placed.outOfStock.description', { order: outOfStock.number, seller: outOfStock.seller.name })}
        />
      ) : submitted ? (
        <Notice align='center' tone='info' title={t('buyer.placed.reserving.title')} description={t('buyer.placed.reserving.description')} />
      ) : (
        <Notice align='center' tone='success' title={t('buyer.placed.reserved.title')} description={t('buyer.placed.reserved.description', { deadline: formatDateTime(deadline) })} />
      )}
      <DataTable
        label={t('buyer.placed.title')}
        columns={columns}
        data={orders}
        getRowId={(o) => o.id}
        onRowClick={(o) => void navigate({ to: '/buyer/orders/$orderId', params: { orderId: o.id } })}
      />
      <DetailLayout
        aside={
          <Section title={t('buyer.placed.dueTitle')}>
            <div className='flex flex-col gap-4'>
              <TotalsList
                rows={[
                  { id: 'goods', label: t('buyer.placed.goods'), value: formatMoney(goodsGross) },
                  { id: 'delivery', label: t('buyer.placed.delivery'), value: formatMoney(deliveryGross) },
                ]}
                totals={[{ id: 'total', label: t('buyer.totals.gross'), value: formatMoney(totalGross) }]}
              />
              <CountdownTimer deadline={deadline} label={t('buyer.placed.countdown')} className='self-start' />
              <Button className='self-start' disabled={!payable.length} onClick={() => openPay()}>
                <CreditCard aria-hidden />
                {t('buyer.placed.payNow')}
              </Button>
            </div>
          </Section>
        }
      >
        <Section title={t('buyer.placed.nextSteps.title')}>
          <ol className='flex flex-col divide-y divide-border'>
            {(
              [
                ['pay', CreditCard],
                ['prepare', Package],
                ['delivery', Truck],
              ] as const
            ).map(([key, Icon]) => (
              <li key={key} className='flex items-start gap-3 py-3 first:pt-0 last:pb-0'>
                <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                  <Icon aria-hidden className='size-4' />
                </span>
                <span className='flex flex-col'>
                  <span className='type-body-strong'>{t(`buyer.placed.nextSteps.${key}.title`)}</span>
                  <span className='type-caption text-muted-foreground'>{t(`buyer.placed.nextSteps.${key}.description`)}</span>
                </span>
              </li>
            ))}
          </ol>
        </Section>
      </DetailLayout>
      <PayOrderDialog open={pay.open} onOpenChange={pay.onOpenChange} order={payOrder} />
    </div>
  );
}
