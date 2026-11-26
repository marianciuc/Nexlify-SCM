import { useNavigate } from '@tanstack/react-router';
import {
  Check,
  CreditCard,
  FastForward,
  Map as MapIcon,
  MessageSquareWarning,
  Send,
  XCircle,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  canAdvanceDemo,
  useAdvanceOrderDemoMutation,
  useConfirmReceiptMutation,
  usePurchaseOrderQuery,
  useSubmitDraftOrderMutation,
} from '@/api/orders/purchase-queries';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { Notice } from '@/components/feedback/Notice';
import { BackLink } from '@/components/navigation/BackLink';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatDateTime, formatMoney } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';
import type { OrderStatus } from '@/types/scm-domain';

import { orderWindowLabel } from '../checkout/PlacedScreen';
import { PayOrderDialog } from '../payment/PayOrderDialog';

import { CancelOrderDialog } from './CancelOrderDialog';
import { DISPUTE_WINDOW_MS, DisputeDialog } from './DisputeDialog';
import { OrderAside } from './OrderAside';
import {
  OrderDeliveryTab,
  OrderDisputeTab,
  OrderInvoicesTab,
  OrderOverviewTab,
  OrderLinesTable,
} from './OrderTabs';
import { PodDialog } from './PodDialog';
import { TrackingSheet } from './TrackingSheet';

const PAYABLE: OrderStatus[] = ['RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED'];
const CANCELLABLE: OrderStatus[] = ['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'PAID', 'IN_PROCESSING', 'SHIPPED'];
type Tab = 'overview' | 'lines' | 'delivery' | 'invoices' | 'dispute';

/** SCR-108 Zamówienie — szczegóły (84 SCR-108.01–09): status-driven header, banners, tabs, overlays. */
export function OrderDetailScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = usePurchaseOrderQuery(orderId);
  const order = query.data;
  const [tab, setTab] = React.useState<Tab>('overview');
  const [docOpen, setDocOpen] = React.useState(false);
  const pay = useUrlDialog('DLG-108');
  const cancel = useUrlDialog('DLG-104');
  const confirm = useUrlDialog('DLG-105');
  const dispute = useUrlDialog('DLG-106');
  const pod = useUrlDialog('DLG-107');
  const track = useUrlDialog('DRW-101');
  const confirmReceipt = useConfirmReceiptMutation();
  const submitDraft = useSubmitDraftOrderMutation();
  const advance = useAdvanceOrderDemoMutation();

  const back = (
    <BackLink to='/buyer/orders' variant='link'>{t('buyer.order.back')}</BackLink>
  );

  if (!order) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: decodeURIComponent(orderId), monoTitle: true }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('buyer.order.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/buyer/orders' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const status = order.status;
  const payable = PAYABLE.includes(status) && !order.riskReview;
  const deliveredAt = order.shipment?.deliveredAt;
  const disputeDeadline = deliveredAt ? new Date(Date.parse(deliveredAt) + DISPUTE_WINDOW_MS) : null;

  const reviewDraft = status === 'DRAFT' && !order.riskReview;
  const onSubmitDraft = () =>
    submitDraft.mutate(
      { orderId: order.id },
      {
        onSuccess: (updated) => toast.success(t('buyer.order.submitted'), { description: updated.number }),
        onError: (error) => toast.error(isApiError(error) ? (error.detail || error.code) : String(error)),
      }
    );

  const actions: React.ReactNode[] = [];
  if (reviewDraft) {
    actions.push(
      <Button key='submit' loading={submitDraft.isPending} onClick={onSubmitDraft}>
        <Send aria-hidden />
        {t('buyer.order.submitDraft')}
      </Button>
    );
  } else if (status === 'DELIVERED') {
    actions.push(
      <Button key='dispute' variant='outline' onClick={dispute.openDialog}>
        <MessageSquareWarning aria-hidden />
        {t('buyer.order.openDispute')}
      </Button>,
      <Button key='confirm' onClick={confirm.openDialog}>
        <Check aria-hidden />
        {t('buyer.order.confirmReceipt')}
      </Button>
    );
  } else {
    if (CANCELLABLE.includes(status))
      actions.push(
        <Button key='cancel' variant='outline' onClick={cancel.openDialog}>
          <XCircle aria-hidden />
          {t('buyer.order.cancel')}
        </Button>
      );
    if (payable)
      actions.push(
        <Button key='pay' onClick={pay.openDialog}>
          <CreditCard aria-hidden />
          {t('buyer.order.pay')}
        </Button>
      );
    if (status === 'SHIPPED')
      actions.push(
        <Button key='track' onClick={track.openDialog}>
          <MapIcon aria-hidden />
          {t('buyer.order.track')}
        </Button>
      );
  }

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: order.number,
        monoTitle: true,
        status: <StatusChip size='md' machine='order' status={order.riskReview ? 'RISK_REVIEW' : status} />,
        meta: t('buyer.order.meta', { seller: order.seller.name, placed: formatDateTime(order.placedAt), window: orderWindowLabel(order) }),
        actions: actions.length ? actions : undefined,
      }}
      tabs={
        <div className='flex flex-col gap-6'>
          <StatusBanner order={order} disputeDeadline={disputeDeadline} onPay={pay.openDialog} onTrack={track.openDialog} onPod={pod.openDialog} />
          <Tabs value={tab} onValueChange={(v) => setTab(v as Tab)}>
            <TabsList variant='line' aria-label={t('buyer.order.tabsLabel')}>
              <TabsTrigger value='overview'>{t('buyer.order.tabs.overview')}</TabsTrigger>
              <TabsTrigger value='lines'>
                {t('buyer.order.tabs.lines')} <TabsCount>{order.lines.length}</TabsCount>
              </TabsTrigger>
              <TabsTrigger value='delivery'>{t('buyer.order.tabs.delivery')}</TabsTrigger>
              <TabsTrigger value='invoices'>
                {t('buyer.order.tabs.invoices')} <TabsCount>{order.invoices.length}</TabsCount>
              </TabsTrigger>
              <TabsTrigger value='dispute'>{t('buyer.order.tabs.dispute')}</TabsTrigger>
            </TabsList>
          </Tabs>
        </div>
      }
      aside={<OrderAside order={order} onTrack={track.openDialog} onTransportDoc={() => setDocOpen(true)} />}
      asideLabel={t('buyer.totals.summary')}
    >
      {/* The panel lives in the main column (DetailPage splits tabs and columns), so it is labelled by name. */}
      <div role='tabpanel' aria-label={t(`buyer.order.tabs.${tab}`)} className='flex flex-col gap-6'>
        {tab === 'overview' ? <OrderOverviewTab order={order} /> : null}
        {tab === 'lines' ? <OrderLinesTable order={order} /> : null}
        {tab === 'delivery' ? <OrderDeliveryTab order={order} onTrack={track.openDialog} onPod={pod.openDialog} /> : null}
        {tab === 'invoices' ? <OrderInvoicesTab order={order} /> : null}
        {tab === 'dispute' ? <OrderDisputeTab order={order} onOpenDispute={status === 'DELIVERED' ? dispute.openDialog : undefined} /> : null}
      </div>
      {canAdvanceDemo(status) ? (
        <Notice align='center'
          tone='neutral'
          title={t('buyer.order.demo.title')}
          description={t('buyer.order.demo.description')}
          action={
            <Button size='sm' variant='outline' loading={advance.isPending} onClick={() => advance.mutate({ orderId: order.id })}>
              <FastForward aria-hidden />
              {t('buyer.order.demo.next')}
            </Button>
          }
        />
      ) : null}

      <PayOrderDialog open={pay.open} onOpenChange={pay.onOpenChange} order={order} />
      <CancelOrderDialog
        open={cancel.open}
        onOpenChange={cancel.onOpenChange}
        order={order}
        onDisputeInstead={() => setTab('dispute')}
      />
      <ConfirmDialog
        open={confirm.open}
        onOpenChange={confirm.onOpenChange}
        title={t('buyer.confirmDialog.title', { order: order.number })}
        description={
          order.pod
            ? t('buyer.confirmDialog.description', { units: order.pod.handlingUnits.split(' · ')[0], at: formatDateTime(order.pod.at), name: order.pod.receivedBy, photos: order.pod.photos })
            : t('buyer.confirmDialog.descriptionNoPod')
        }
        confirmLabel={t('buyer.confirmDialog.confirm')}
        cancelLabel={t('buyer.confirmDialog.dispute')}
        onCancel={() => setTimeout(dispute.openDialog, 0)}
        onConfirm={async () => {
          await confirmReceipt.mutateAsync({ orderId: order.id });
          toast.success(t('buyer.confirmDialog.toast'), { description: order.number });
        }}
      />
      <DisputeDialog open={dispute.open} onOpenChange={dispute.onOpenChange} order={order} />
      <PodDialog open={pod.open} onOpenChange={pod.onOpenChange} order={order} />
      <TrackingSheet open={track.open} onOpenChange={track.onOpenChange} orderId={order.id} />
      <PdfViewerDialog
        open={docOpen}
        onOpenChange={setDocOpen}
        documentNumber={order.shipment?.number ?? ''}
        documentType={t('buyer.order.transportDoc')}
        src={null}
        onDownload={() => toast.info(t('buyer.order.downloading'), { duration: 3000 })}
      />
    </DetailPage>
  );
}

function StatusBanner({
  order,
  disputeDeadline,
  onPay,
  onTrack,
  onPod,
}: {
  order: PurchaseOrder;
  disputeDeadline: Date | null;
  onPay: () => void;
  onTrack: () => void;
  onPod: () => void;
}) {
  const { t } = useTranslation();
  const s = order.status;
  if (order.riskReview) return <Notice align='center' tone='info' title={t('buyer.order.banner.risk.title')} description={t('buyer.order.banner.risk.description')} />;
  if (s === 'DRAFT')
    return (
      <Notice align='center'
        tone='warning'
        title={t('buyer.order.banner.draft.title')}
        description={[t('buyer.order.banner.draft.description'), ...(order.importFlags ?? []).map((f) => t(`buyer.order.banner.draft.flags.${f}`))].join(' ')}
      />
    );
  if (s === 'RESERVED' || s === 'AWAITING_PAYMENT')
    return (
      <Notice align='center'
        tone='warning'
        title={t('buyer.order.banner.awaiting.title')}
        description={
          <span className='flex flex-wrap items-center gap-2'>
            {t('buyer.order.banner.awaiting.description', { amount: formatMoney(order.totalGross), deadline: formatDateTime(order.paymentDueAt) })}
            <CountdownTimer deadline={order.paymentDueAt} />
          </span>
        }
        action={
          <Button size='sm' onClick={onPay}>
            {t('buyer.order.pay')}
          </Button>
        }
      />
    );
  if (s === 'PAYMENT_FAILED')
    return (
      <Notice align='center'
        tone='danger'
        title={t('buyer.order.banner.failed.title')}
        description={t('buyer.order.banner.failed.description')}
        action={
          <Button size='sm' variant='outline' onClick={onPay}>
            {t('buyer.order.retryPayment')}
          </Button>
        }
      />
    );
  if (s === 'PAID' || s === 'IN_PROCESSING')
    return <Notice align='center' tone='success' title={t(`buyer.order.banner.${s === 'PAID' ? 'paid' : 'processing'}.title`)} description={t(`buyer.order.banner.${s === 'PAID' ? 'paid' : 'processing'}.description`)} />;
  if (s === 'SHIPPED')
    return (
      <Notice align='center'
        tone='info'
        title={t('buyer.order.banner.shipped.title')}
        description={t('buyer.order.banner.shipped.description', { window: orderWindowLabel(order) })}
        action={
          <Button size='sm' variant='outline' onClick={onTrack}>
            {t('buyer.order.track')}
          </Button>
        }
      />
    );
  if (s === 'DELIVERED')
    return (
      <Notice align='center'
        tone='info'
        title={t('buyer.order.banner.delivered.title', { at: formatDateTime(order.shipment?.deliveredAt) })}
        description={t('buyer.order.banner.delivered.description', { deadline: disputeDeadline ? formatDateTime(disputeDeadline) : '—' })}
        action={
          order.pod ? (
            <Button size='sm' variant='outline' onClick={onPod}>
              {t('buyer.order.pod')}
            </Button>
          ) : undefined
        }
      />
    );
  if (s === 'DISPUTED')
    return (
      <Notice align='center' tone='warning' title={t('buyer.order.banner.disputed.title')} description={t('buyer.order.banner.disputed.description', { number: order.dispute?.number ?? '' })} />
    );
  if (s === 'COMPLETED') return <Notice align='center' tone='success' title={t('buyer.order.banner.completed.title')} description={t('buyer.order.banner.completed.description')} />;
  if (s === 'CANCELLED' || s === 'CANCELLED_OUT_OF_STOCK')
    return (
      <Notice align='center'
        tone='neutral'
        title={t(`buyer.order.banner.${s === 'CANCELLED' ? 'cancelled' : 'outOfStock'}.title`)}
        description={
          order.cancelReason
            ? t('buyer.order.banner.cancelled.reason', { reason: t(`buyer.cancelDialog.reasons.${order.cancelReason}`) })
            : t('buyer.order.banner.outOfStock.description')
        }
      />
    );
  return null;
}
