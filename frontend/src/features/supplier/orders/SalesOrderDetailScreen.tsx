import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowRight, FileText, MessageSquareReply, PackageOpen, ReceiptText, Send, TrendingUp, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useInvoicePdf } from '@/api/billing/invoice-pdf';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { isApiError } from '@/api/http';
import { profitOf } from '@/api/orders/sales-fixtures';
import { SELLER_CANCELLABLE, useSalesOrderQuery } from '@/api/orders/sales-queries';
import type { SalesOrder, SalesOrderLine } from '@/api/orders/sales-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { IconList, IconListItem } from '@/components/data/IconList';
import { deliveryCarrierLabel } from '@/components/domain/orders/delivery-carrier';
import { OrderTimeline, type TimelineStep } from '@/components/domain/orders/OrderTimeline';
import { Notice, type NoticeTone } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { PriceSourceTag } from '@/components/money/PriceSourceTag';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { PodPhotoGallery } from '@/features/logistics/pod/PodPhotoGallery';
import { formatDateTime, formatDayMonth, formatDeliveryWindow, formatMoney, formatNip, formatQuantity, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';

import { pct, useCanSeeMoney } from '../common/sales';

import { DisputeResponseDialog } from './DisputeResponseDialog';
import { SellerCancelDialog } from './SellerCancelDialog';

/** SCR-214 Zamówienie sprzedaży — szczegóły. 84: .01 Realizuj → SCR-317, .02 → SCR-223, .03 → DLG-208, .04 → DLG-209, .05 WZ → DLG-010. */
export function SalesOrderDetailScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const money = useCanSeeMoney();
  const query = useSalesOrderQuery(orderId);
  const cancel = useUrlDialog('DLG-208');
  const respond = useUrlDialog('DLG-209');
  const [doc, setDoc] = React.useState<{ number: string; type: string; invoice?: boolean } | null>(null);
  // Invoices have a PDF in billing; WZ has no PDF endpoint yet (inventory serves the document as JSON only).
  const docFile = useInvoicePdf(doc?.invoice ? doc.number : null);
  const order = query.data;

  const back = <BackLink to='/supplier/orders'>{t('supplier.sales.orderDetail.back')}</BackLink>;

  if (!order) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: decodeURIComponent(orderId), monoTitle: true }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('supplier.sales.orderDetail.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/supplier/orders' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const canCancel = SELLER_CANCELLABLE.includes(order.status) && !order.riskReview;
  const canPick = order.stage === 'toPick' || order.stage === 'ready';
  const canRespond = order.stage === 'disputed' && !order.sellerResponse;
  const showProfit = money && !['new', 'risk', 'cancelled'].includes(order.stage);
  const profit = profitOf(order);
  const goodsInvoice = order.invoices.find((i) => i.kind === 'GOODS');

  const actions: React.ReactNode[] = [];
  if (canCancel) {
    actions.push(
      <Button key='cancel' variant='ghost' onClick={cancel.openDialog}>
        <X aria-hidden />
        {t('supplier.sales.orderDetail.cancel')}
      </Button>,
    );
  }
  if (showProfit) {
    actions.push(
      <Link key='profit' to='/supplier/profit/$orderId' params={{ orderId: order.id }} className={buttonVariants({ variant: 'outline' })}>
        <TrendingUp aria-hidden />
        {t('supplier.sales.orderDetail.profit')}
      </Link>,
    );
  }
  if (canRespond) {
    actions.push(
      <Button key='respond' onClick={respond.openDialog}>
        <MessageSquareReply aria-hidden />
        {t('supplier.sales.orderDetail.respond')}
      </Button>,
    );
  } else if (canPick) {
    actions.push(
      <Link key='pick' to='/supplier/orders/$orderId/fulfillment' params={{ orderId: order.id }} className={buttonVariants()}>
        <PackageOpen aria-hidden />
        {t('supplier.sales.orderDetail.pick')}
      </Link>,
    );
  }

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: order.number,
        monoTitle: true,
        status: <StatusChip size='md' machine='order' status={order.riskReview && order.status === 'SUBMITTED' ? 'RISK_REVIEW' : order.status} />,
        meta: t('supplier.sales.orderDetail.meta', {
          buyer: order.buyer.legalName,
          placed: formatDateTime(order.placedAt),
          window: formatDeliveryWindow(order.window.start, order.window.end),
        }),
        actions: actions.length ? actions : undefined,
      }}
      above={<StageBanner order={order} onRespond={canRespond ? respond.openDialog : undefined} />}
      aside={
        <>
          {showProfit ? (
            <Section title={t('supplier.sales.orderDetail.settlement.title')}>
              <KeyValueList
                items={[
                  { id: 'goods', label: t('supplier.sales.orderDetail.settlement.goods'), value: formatMoney(profit.revenue) },
                  { id: 'commission', label: t('supplier.sales.orderDetail.settlement.commission', { pct: order.commissionPct }), value: formatMoney(`-${profit.commission}`) },
                  { id: 'cogs', label: t('supplier.sales.orderDetail.settlement.cogs'), value: formatMoney(`-${profit.cogs}`) },
                ]}
              />
              <div className='mt-2 border-t border-border pt-2'>
                <KeyValueList
                  items={[
                    {
                      id: 'profit',
                      label: t('supplier.sales.orderDetail.settlement.profit'),
                      value: <span className='type-heading-3 text-status-success-fg tabular-nums'>{formatMoney(profit.profit)}</span>,
                    },
                    { id: 'margin', label: t('supplier.sales.orderDetail.settlement.margin'), value: pct(profit.marginPct) },
                  ]}
                />
              </div>
              <Link
                to='/supplier/profit/$orderId'
                params={{ orderId: order.id }}
                className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), 'mt-2 type-body-strong')}
              >
                <ArrowRight aria-hidden />
                {t('supplier.sales.orderDetail.profit')}
              </Link>
            </Section>
          ) : null}
          <Section title={t('supplier.sales.orderDetail.documents.title')}>
            <IconList label={t('supplier.sales.orderDetail.documents.title')}>
              {order.goodsIssue ? (
                <DocumentRow
                  icon={FileText}
                  number={order.goodsIssue.number}
                  caption={t(`supplier.sales.orderDetail.documents.wz.${order.goodsIssue.status}`)}
                  chip={<StatusChip machine='warehouseDocument' status={order.goodsIssue.status === 'DRAFT' ? 'DRAFT' : 'POSTED'} />}
                  onOpen={fixturesEnabled() ? () => setDoc({ number: order.goodsIssue!.number, type: t('supplier.sales.orderDetail.documents.wzType') }) : undefined}
                />
              ) : null}
              {goodsInvoice ? (
                <DocumentRow
                  icon={ReceiptText}
                  number={goodsInvoice.number}
                  caption={t('supplier.sales.orderDetail.documents.invoice')}
                  chip={
                    goodsInvoice.status === 'CANCELLED' ? (
                      <StatusChip machine='invoice' status='CANCELLED' />
                    ) : (
                      <StatusChip tone='success' icon={Send} label={t('supplier.sales.orderDetail.documents.sent')} />
                    )
                  }
                  onOpen={() => setDoc({ number: goodsInvoice.number, type: t('supplier.sales.orderDetail.documents.invoiceType'), invoice: true })}
                />
              ) : null}
            </IconList>
          </Section>
          {!fixturesEnabled() && ['delivered', 'completed', 'disputed'].includes(order.stage) ? (
            <Section title={t('logistics.podPhotos.title')}>
              <PodPhotoGallery orderId={order.id} hideTitle />
            </Section>
          ) : null}
          <Section title={t('supplier.sales.orderDetail.buyer.title')}>
            <KeyValueList
              items={[
                { id: 'company', label: t('supplier.sales.orderDetail.buyer.company'), value: order.buyer.legalName },
                { id: 'nip', label: t('supplier.sales.orderDetail.buyer.nip'), value: formatNip(order.buyer.nip), mono: true },
                { id: 'address', label: t('supplier.sales.orderDetail.buyer.delivery'), value: order.buyer.address },
                { id: 'carrier', label: t('common.deliveryCarrier.label'), value: deliveryCarrierLabel(t, order.delivery) },
              ]}
            />
          </Section>
        </>
      }
      asideLabel={t('supplier.sales.orderDetail.asideLabel')}
    >
      <LinesSection order={order} />
      <Section title={t('supplier.sales.orderDetail.timeline.title')}>
        <OrderTimeline steps={timelineSteps(order, t)} className='mx-auto w-full max-w-sm' />
      </Section>

      <SellerCancelDialog open={cancel.open} onOpenChange={cancel.onOpenChange} order={order} />
      <DisputeResponseDialog open={respond.open} onOpenChange={respond.onOpenChange} order={order} />
      <PdfViewerDialog
        open={Boolean(doc)}
        onOpenChange={(open) => (open ? undefined : setDoc(null))}
        documentNumber={doc?.number ?? ''}
        documentType={doc?.type ?? ''}
        src={docFile.src}
        loading={docFile.loading}
        error={docFile.error}
        onDownload={fixturesEnabled() ? () => toast.info(t('supplier.sales.orders.downloading'), { duration: 3000 }) : undefined}
      />
    </DetailPage>
  );
}

function DocumentRow({
  icon,
  number,
  caption,
  chip,
  onOpen,
}: {
  icon: typeof FileText;
  number: string;
  caption: string;
  chip: React.ReactNode;
  /** Omitted when the document has no viewable file: the number is shown as plain text. */
  onOpen?: () => void;
}) {
  return (
    <IconListItem truncate
      icon={icon}
      title={
        !onOpen ? (
          <span className='type-mono truncate text-foreground'>{number}</span>
        ) : (
        <button type='button' onClick={onOpen} className='type-mono truncate text-left text-foreground hover:underline focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none'>
          {number}
        </button>
        )
      }
      caption={caption}
      trailing={chip}
    />
  );
}

function LinesSection({ order }: { order: SalesOrder }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<SalesOrderLine>[]>(
    () => [
      {
        id: 'product',
        header: t('supplier.sales.orderDetail.lines.product'),
        meta: { label: t('supplier.sales.orderDetail.lines.product'), mobile: 'title' },
        cell: ({ row }) => (
          <span className='block truncate' title={row.original.productName}>
            {row.original.productName}
          </span>
        ),
      },
      {
        id: 'qty',
        header: t('supplier.sales.orderDetail.lines.quantity'),
        meta: { label: t('supplier.sales.orderDetail.lines.quantity'), type: 'number', width: '96px' },
        cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit),
      },
      {
        id: 'price',
        header: t('supplier.sales.orderDetail.lines.price'),
        meta: { label: t('supplier.sales.orderDetail.lines.price'), type: 'number', width: '96px' },
        cell: ({ row }) => formatMoney(row.original.unitPrice),
      },
      {
        id: 'source',
        header: t('supplier.sales.orderDetail.lines.source'),
        meta: { label: t('supplier.sales.orderDetail.lines.source'), width: '120px', headerClassName: 'pl-4', cellClassName: 'pl-4' },
        cell: ({ row }) => <PriceSourceTag source={row.original.priceSource} />,
      },
      {
        id: 'batches',
        header: t('supplier.sales.orderDetail.lines.batches'),
        meta: { label: t('supplier.sales.orderDetail.lines.batches'), type: 'mono', width: '160px' },
        cell: ({ row }) => (
          <span className='flex flex-col'>
            {row.original.allocations.map((a) => (
              <span key={a.batch}>{`${a.batch} · ${a.quantity}`}</span>
            ))}
          </span>
        ),
      },
      {
        id: 'net',
        header: t('supplier.sales.orderDetail.lines.net'),
        meta: { label: t('supplier.sales.orderDetail.lines.net'), type: 'number', width: '120px' },
        cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.lineNet)}</span>,
      },
    ],
    [t],
  );
  return (
    <Section title={t('supplier.sales.orderDetail.lines.title')} contentClassName='pt-3'>
      <DataTable label={t('supplier.sales.orderDetail.lines.title')} columns={columns} data={order.lines} getRowId={(l) => l.offerId} density='compact' />
    </Section>
  );
}

function StageBanner({ order, onRespond }: { order: SalesOrder; onRespond?: () => void }) {
  const { t } = useTranslation();
  const paidAt = order.history.find((h) => h.status === 'PAID')?.at;
  const make = (tone: NoticeTone, key: string, params: Record<string, string> = {}, action?: React.ReactNode) => (
    <Notice tone={tone} layout='banner' title={t(`supplier.sales.orderDetail.banner.${key}.title`, params)} action={action}>
      {t(`supplier.sales.orderDetail.banner.${key}.text`, params)}
    </Notice>
  );
  switch (order.stage) {
    case 'risk':
      return make('danger', 'risk');
    case 'new':
      return make('info', 'reserved');
    case 'toPick':
      return order.status === 'PAID' && paidAt
        ? make('info', 'paid', {
            amount: formatMoney(Number(order.paidGross) > 0 ? order.paidGross : order.totalGross),
            paidAt: `${formatDayMonth(paidAt)}, ${formatTime(paidAt)}`,
            readyBy: order.readyBy ? `${formatDayMonth(order.readyBy)}, ${formatTime(order.readyBy)}` : '',
          })
        : make('info', 'queued');
    case 'ready':
      return make('success', 'ready', { trip: order.pickupTrip ?? '' });
    case 'shipped':
      return make('info', 'shipped', { shipment: order.shipment?.number ?? '', trip: order.shipment?.trip ?? order.pickupTrip ?? '' });
    case 'delivered':
      return make('success', 'delivered', { date: formatDateTime(order.shipment?.deliveredAt ?? order.window.end) });
    case 'disputed':
      return order.sellerResponse
        ? make('info', 'responded', { dispute: order.dispute?.number ?? '' })
        : make(
            'warning',
            'disputed',
            { dispute: order.dispute?.number ?? '' },
            onRespond ? (
              <Button size='sm' variant='outline' onClick={onRespond}>
                {t('supplier.sales.orderDetail.respond')}
              </Button>
            ) : undefined,
          );
    case 'cancelled':
      return (
        <Notice tone='neutral' layout='banner' title={t('supplier.sales.orderDetail.banner.cancelled.title')}>
          {order.sellerCancel
            ? t('supplier.sales.orderDetail.banner.cancelled.bySeller', { reason: t(`supplier.sales.cancel.reasons.${order.sellerCancel.reason}`), message: order.sellerCancel.message })
            : t('supplier.sales.orderDetail.banner.cancelled.text')}
        </Notice>
      );
    default:
      return null;
  }
}

type TFn = ReturnType<typeof useTranslation>['t'];

/** Seller timeline (Figma "Przebieg"): Złożone → Opłacone → Do kompletacji → Odbiór → Doręczenie. */
function timelineSteps(order: SalesOrder, t: TFn): TimelineStep[] {
  const at = (status: string) => order.history.find((h) => h.status === status);
  const submitted = at('SUBMITTED');
  const paid = at('PAID');
  const shipped = at('SHIPPED');
  const delivered = at('DELIVERED');
  const flow = ['new', 'risk', 'toPick', 'ready', 'shipped', 'delivered', 'completed', 'disputed'];
  const paidDone = Boolean(paid) || flow.indexOf(order.stage) >= 2;
  const stepState = (doneWhen: boolean, currentWhen: boolean): TimelineStep['state'] => (doneWhen ? 'Done' : currentWhen ? 'Current' : 'Future');
  const isPicked = ['ready', 'shipped', 'delivered', 'completed', 'disputed'].includes(order.stage);
  const isShipped = ['shipped', 'delivered', 'completed', 'disputed'].includes(order.stage);
  const isDelivered = ['delivered', 'completed', 'disputed'].includes(order.stage);
  const steps: TimelineStep[] = [
    {
      key: 'submitted',
      label: t('supplier.sales.orderDetail.timeline.submitted'),
      state: 'Done',
      meta: submitted ? `${formatDateTime(submitted.at)} · ${submitted.note}` : undefined,
    },
    {
      key: 'paid',
      label: t('supplier.sales.orderDetail.timeline.paid'),
      state: stepState(paidDone, order.stage === 'new' || order.stage === 'risk'),
      meta: paid ? `${formatDateTime(paid.at)} · ${paid.note}` : t('supplier.sales.orderDetail.timeline.awaitingPayment'),
    },
    {
      key: 'pick',
      label: t('supplier.sales.orderDetail.timeline.pick'),
      state: stepState(isPicked, order.stage === 'toPick'),
      meta: t('supplier.sales.orderDetail.timeline.pickMeta'),
    },
    {
      key: 'pickup',
      label: t('supplier.sales.orderDetail.timeline.pickup'),
      state: stepState(isShipped, order.stage === 'ready'),
      meta: shipped
        ? `${formatDateTime(shipped.at)} · ${t('supplier.sales.orderDetail.timeline.trip', { trip: order.shipment?.trip ?? order.pickupTrip ?? '' })}`
        : `${t('supplier.sales.orderDetail.timeline.trip', { trip: order.pickupTrip ?? 'TR-0412' })} · ${formatDayMonth(order.window.start)}`,
    },
    {
      key: 'delivery',
      label: t('supplier.sales.orderDetail.timeline.delivery'),
      state: stepState(isDelivered, order.stage === 'shipped'),
      meta: delivered
        ? `${formatDateTime(delivered.at)} · ${delivered.note}`
        : t('supplier.sales.orderDetail.timeline.window', { from: formatTime(order.window.start), to: formatTime(order.window.end) }),
    },
  ];
  if (order.stage === 'cancelled') {
    const cancelled = at('CANCELLED');
    const stop = steps.findIndex((s) => s.state !== 'Done');
    const cut = stop < 0 ? steps.length : stop;
    return [
      ...steps.slice(0, cut),
      { key: 'cancelled', label: t('status.salesStage.cancelled'), state: 'Failed', meta: cancelled ? `${formatDateTime(cancelled.at)} · ${cancelled.note}` : undefined },
    ];
  }
  if (order.stage === 'disputed') {
    steps.push({ key: 'disputed', label: t('status.salesStage.disputed'), state: 'Failed', meta: order.dispute?.number });
  }
  return steps;
}
