import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { FileCheck, Map as MapIcon, MessageSquareWarning, PackageOpen } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import type { OrderInvoiceRef, PurchaseOrder, PurchaseOrderLine } from '@/api/orders/purchase-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { tripDriverLabel } from '@/components/domain/orders/delivery-carrier';
import { OrderTimeline, orderTimelineSteps } from '@/components/domain/orders/OrderTimeline';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { DocumentNumber } from '@/components/money/DocumentNumber';
import { PriceSourceTag } from '@/components/money/PriceSourceTag';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { BuyerParcelsPanel } from '@/features/courier/BuyerParcelsPanel';
import { PodPhotoGallery } from '@/features/logistics/pod/PodPhotoGallery';
import { formatDateTime, formatMoney, formatQuantity } from '@/lib/format';
import type { OrderStatus } from '@/types/scm-domain';

import { orderWindowLabel } from '../checkout/PlacedScreen';

const lineHelper = createColumnHelper<PurchaseOrderLine>();
const invoiceHelper = createColumnHelper<OrderInvoiceRef>();

export function OrderLinesTable({ order }: { order: PurchaseOrder }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<PurchaseOrderLine>[]>(
    () => [
      lineHelper.accessor('productName', {
        header: t('buyer.basket.table.product'),
        meta: { label: t('buyer.basket.table.product'), mobile: 'title' },
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
      }),
      lineHelper.accessor('quantity', {
        header: t('buyer.basket.table.quantity'),
        meta: { label: t('buyer.basket.table.quantity'), width: '110px' },
        cell: (info) => <TextCell>{formatQuantity(info.getValue(), info.row.original.unit)}</TextCell>,
      }),
      lineHelper.accessor('unitPrice', {
        header: t('buyer.basket.table.unitPrice'),
        meta: { type: 'number', label: t('buyer.basket.table.unitPrice'), width: '110px' },
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
      }),
      lineHelper.accessor('priceSource', {
        header: t('buyer.order.priceSource'),
        meta: { label: t('buyer.order.priceSource'), width: '140px' },
        cell: (info) => <PriceSourceTag source={info.getValue()} />,
      }),
      lineHelper.accessor('lineNet', {
        header: t('buyer.basket.table.net'),
        meta: { type: 'number', label: t('buyer.basket.table.net'), mobile: 'trailing', width: '130px' },
        cell: (info) => <NumberCell className='font-semibold'>{formatMoney(info.getValue())}</NumberCell>,
      }),
    ],
    [t]
  );
  return <DataTable label={t('buyer.order.tabs.lines')} columns={columns} data={order.lines} getRowId={(l) => l.offerId} density='compact' />;
}

/** Przegląd: status machine timeline from `order_status_history` + the lines. */
export function OrderOverviewTab({ order }: { order: PurchaseOrder }) {
  const { t } = useTranslation();
  const meta = Object.fromEntries(order.history.map((h) => [h.status, `${formatDateTime(h.at)} · ${h.note}`])) as Partial<
    Record<OrderStatus, React.ReactNode>
  >;
  const steps = orderTimelineSteps(order.status, {
    meta,
    t: (key) => t(key),
  });
  return (
    <>
      <Section title={t('buyer.order.progress')}>
        <OrderTimeline steps={steps} className='mx-auto max-w-[320px]' />
      </Section>
      <Section title={t('buyer.order.tabs.lines')}>
        <OrderLinesTable order={order} />
      </Section>
    </>
  );
}

export function OrderDeliveryTab({ order, onTrack, onPod }: { order: PurchaseOrder; onTrack: () => void; onPod: () => void }) {
  const { t } = useTranslation();
  // the parcels the seller sent by courier (hidden while there is none)
  const parcels = <BuyerParcelsPanel orderId={order.id} />;
  if (!order.shipment) {
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        {fixturesEnabled() ? null : parcels}
        <Section>
          <EmptyState
            size='inline'
            icon={PackageOpen}
            title={t('buyer.order.noShipment.title')}
            description={t('buyer.order.noShipment.description', { window: orderWindowLabel(order) })}
          />
        </Section>
      </div>
    );
  }
  return (
    <div className='flex min-w-0 flex-col gap-5'>
    {fixturesEnabled() ? null : parcels}
    <Section
      title={t('buyer.order.shipmentTitle')}
      actions={
        <>
          <Button size='sm' variant='outline' onClick={onTrack}>
            <MapIcon aria-hidden />
            {t('buyer.order.track')}
          </Button>
          {order.pod ? (
            <Button size='sm' variant='outline' onClick={onPod}>
              <FileCheck aria-hidden />
              {t('buyer.order.pod')}
            </Button>
          ) : null}
        </>
      }
    >
      <KeyValueList
        items={[
          { id: 'shipment', label: t('buyer.order.shipment'), value: order.shipment.number, mono: true },
          { id: 'trip', label: t('buyer.order.trip'), value: tripDriverLabel(order.shipment.trip, order.shipment.driver) },
          { id: 'window', label: t('buyer.order.window'), value: orderWindowLabel(order) },
          { id: 'address', label: t('buyer.order.address'), value: `${order.location.name}, ${order.location.address}, ${order.location.city}` },
          ...(order.shipment.deliveredAt
            ? [{ id: 'delivered', label: t('buyer.order.deliveredAt'), value: formatDateTime(order.shipment.deliveredAt) }]
            : []),
        ]}
      />
      {/* Live mode: PoD photos uploaded by the driver (logistic PoD store); the PoD summary dialog is fixture-only. */}
      {!fixturesEnabled() && order.shipment.deliveredAt ? <PodPhotoGallery orderId={order.id} className='mt-4' /> : null}
    </Section>
    </div>
  );
}

/** Faktury: GOODS + TRANSPORT; a row opens SCR-110 (84 SCR-108.06). */
export function OrderInvoicesTab({ order }: { order: PurchaseOrder }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const columns = React.useMemo<DataTableColumn<OrderInvoiceRef>[]>(
    () => [
      invoiceHelper.accessor('number', {
        header: t('buyer.order.invoices.number'),
        meta: { type: 'mono', label: t('buyer.order.invoices.number'), mobile: 'title' },
        cell: (info) => <DocumentNumber value={info.getValue()} copy={false} />,
      }),
      invoiceHelper.accessor('kind', {
        header: t('buyer.order.invoices.kind'),
        meta: { label: t('buyer.order.invoices.kind') },
        cell: (info) => <TextCell>{t(`buyer.order.invoices.kinds.${info.getValue()}`)}</TextCell>,
      }),
      invoiceHelper.accessor('gross', {
        header: t('buyer.order.invoices.gross'),
        meta: { type: 'number', label: t('buyer.order.invoices.gross'), mobile: 'trailing' },
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
      }),
      invoiceHelper.accessor('paid', {
        header: t('buyer.order.paid'),
        meta: { type: 'number', label: t('buyer.order.paid') },
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
      }),
      invoiceHelper.accessor('status', {
        header: t('buyer.placed.table.status'),
        meta: { type: 'status', label: t('buyer.placed.table.status') },
        cell: (info) => (
          <StatusCell>
            <StatusChip machine='invoice' status={info.getValue()} />
          </StatusCell>
        ),
      }),
    ],
    [t]
  );
  return (
    <Section title={t('buyer.order.tabs.invoices')} flush>
      <DataTable
        variant='plain'
        label={t('buyer.order.tabs.invoices')}
        columns={columns}
        data={order.invoices}
        getRowId={(i) => i.id}
        onRowClick={(i) => void navigate({ href: `/buyer/invoices/${encodeURIComponent(i.id)}` })}
      />
    </Section>
  );
}

export function OrderDisputeTab({ order, onOpenDispute }: { order: PurchaseOrder; onOpenDispute?: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  if (!order.dispute) {
    return (
      <Section>
        <EmptyState
          size='inline'
          icon={MessageSquareWarning}
          title={t('buyer.order.noDispute.title')}
          description={t('buyer.order.noDispute.description')}
          actions={
            onOpenDispute ? (
              <Button size='sm' variant='outline' onClick={onOpenDispute}>
                {t('buyer.order.openDispute')}
              </Button>
            ) : undefined
          }
        />
      </Section>
    );
  }
  const d = order.dispute;
  return (
    <Section
      title={t('buyer.order.disputeTitle')}
      actions={
        <Button size='sm' variant='outline' onClick={() => void navigate({ href: `/buyer/claims/${encodeURIComponent(d.number)}` })}>
          {t('buyer.order.disputeOpen')}
        </Button>
      }
    >
      <KeyValueList
        items={[
          { id: 'number', label: t('buyer.order.disputeNumber'), value: d.number, mono: true },
          { id: 'status', label: t('buyer.placed.table.status'), value: <StatusChip machine='dispute' status={d.status} /> },
          { id: 'reason', label: t('buyer.disputeDialog.reason'), value: t(`buyer.disputeDialog.reasons.${d.reason}`) },
        ]}
      />
    </Section>
  );
}
