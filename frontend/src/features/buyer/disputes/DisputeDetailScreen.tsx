import { useNavigate } from '@tanstack/react-router';
import { Building2, CircleDot, MessagesSquare, PenLine, ShieldCheck, User } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useInvoicePdf } from '@/api/billing/invoice-pdf';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { isApiError } from '@/api/http';
import { useBuyerDisputeQuery } from '@/api/orders/buyer-docs-queries';
import type { BuyerDispute, DisputeMessage } from '@/api/orders/buyer-docs-types';
import { OrderTimeline, type TimelineStep } from '@/components/domain/orders/OrderTimeline';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDate, formatDateTime, formatDayMonth, formatMoney, formatQuantity, formatTime } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { PodDialog } from '../order/PodDialog';

import { DisputeCommentDialog } from './DisputeCommentDialog';

const HOUR = 3600 * 1000;
const RESOLVED = new Set(['RESOLVED_ACCEPTED', 'RESOLVED_CREDIT', 'RESOLVED_REFUND']);
const ROLE_ICON = { buyer: User, seller: Building2, moderator: ShieldCheck } as const;

/**
 * SCR-123 Spór — szczegóły (Figma 93:9855; S1–S5 = `?scenario=open|review|accepted|credit|refund`). Reads the shared
 * dispute store. 84: .01 Dodaj komentarz (toast "Dodano komentarz"), .02 Korekta faktury → DLG-010, .03 → SCR-108.
 */
export function DisputeDetailScreen({ disputeId }: { disputeId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerDisputeQuery(disputeId);
  const [commentOpen, setCommentOpen] = React.useState(false);
  const pod = useUrlDialog('DLG-107');
  const [pdfOpen, setPdfOpen] = React.useState(false);
  const data = query.data;
  // The correction invoice (FK/…) is a billing invoice: its PDF comes from the same endpoint.
  const correctionPdf = useInvoicePdf(pdfOpen ? data?.dispute.correctionNumber : null);

  if (!data) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ title: t('buyer.dispute.title', { number: disputeId }) }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('buyer.dispute.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/buyer/claims' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const { dispute, order } = data;
  const amount = dispute.resolutionGross ?? dispute.claimGross;
  // 84 SCR-123.03 → SCR-108; without the order in this account's store, back goes to the disputes list.
  const back = dispute.hasOrder ? (
    <BackLink to='/buyer/orders/$orderId' params={{ orderId: dispute.orderId }} variant='link'>
      {dispute.orderNumber}
    </BackLink>
  ) : (
    <BackLink to='/buyer/claims' variant='link'>
      {dispute.orderNumber}
    </BackLink>
  );

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: t('buyer.dispute.title', { number: dispute.number }),
        status: <StatusChip size='md' machine='dispute' status={dispute.status} />,
        meta: t('buyer.dispute.meta', {
          order: dispute.orderNumber,
          seller: dispute.sellerName,
          reason: t(`buyer.disputeDialog.reasons.${dispute.reason}`).toLowerCase(),
          quantity: dispute.quantity,
          unit: dispute.unit,
          amount: formatMoney(dispute.claimGross),
        }),
        actions: [
          dispute.correctionNumber ? (
            <Button key='correction' variant='outline' onClick={() => setPdfOpen(true)}>
              <CircleDot aria-hidden />
              {t('buyer.dispute.correction')}
            </Button>
          ) : null,
          <Button key='comment' onClick={() => setCommentOpen(true)}>
            <MessagesSquare aria-hidden />
            {t('buyer.dispute.addComment')}
          </Button>,
        ].filter(Boolean),
      }}
      above={<DisputeBanner dispute={dispute} />}
      aside={
        <>
          <Section title={t('buyer.dispute.claim.title')}>
            <KeyValueList
              items={[
                { id: 'reason', label: t('buyer.dispute.claim.reason'), value: t(`buyer.disputeDialog.reasons.${dispute.reason}`) },
                { id: 'line', label: t('buyer.dispute.claim.line'), value: dispute.productName },
                { id: 'quantity', label: t('buyer.dispute.claim.quantity'), value: formatQuantity(dispute.quantity, dispute.unit) },
                { id: 'amount', label: t('buyer.dispute.claim.amount'), value: t('buyer.dispute.claim.amountValue', { amount: formatMoney(amount) }) },
                {
                  id: 'decision',
                  label: t('buyer.dispute.claim.decision'),
                  value: RESOLVED.has(dispute.status) ? <StatusChip machine='dispute' status={dispute.status} /> : <span className='text-muted-foreground'>{t('buyer.dispute.claim.noDecision')}</span>,
                },
              ]}
            />
          </Section>
          <Section title={t('buyer.dispute.evidence.title')}>
            <KeyValueList
              items={[
                {
                  id: 'pod',
                  label: t('buyer.dispute.evidence.pod'),
                  value: dispute.delivery
                    ? t('buyer.dispute.evidence.podValue', { name: dispute.delivery.signedBy, photos: dispute.delivery.photos })
                    : order?.pod
                      ? t('buyer.dispute.evidence.podValue', { name: order.pod.receivedBy, photos: order.pod.photos })
                      : t('buyer.dispute.evidence.noPod'),
                },
                {
                  id: 'shortage',
                  label: t('buyer.dispute.evidence.shortage'),
                  value: dispute.delivery?.podNote || order?.pod?.shortage ? t('buyer.dispute.evidence.shortageYes') : t('buyer.dispute.evidence.shortageNo'),
                },
                { id: 'photos', label: t('buyer.dispute.evidence.photos'), value: dispute.buyerPhotos },
              ]}
            />
            {order?.pod ? (
              <Button variant='outline' className='mt-3' onClick={pod.openDialog}>
                <PenLine aria-hidden />
                {t('buyer.dispute.evidence.showPod')}
              </Button>
            ) : null}
          </Section>
        </>
      }
      asideLabel={t('buyer.dispute.claim.title')}
    >
      <Section title={t('buyer.dispute.timeline.title')}>
        <OrderTimeline steps={timelineSteps(dispute, t)} className='mx-auto max-w-[360px]' />
      </Section>
      <Messages messages={dispute.messages} />

      <DisputeCommentDialog open={commentOpen} onOpenChange={setCommentOpen} dispute={dispute} />
      {order?.pod ? <PodDialog open={pod.open} onOpenChange={pod.onOpenChange} order={order} /> : null}
      <PdfViewerDialog
        open={pdfOpen}
        onOpenChange={setPdfOpen}
        documentNumber={dispute.correctionNumber ?? ''}
        documentType={t('buyer.invoice.correctionType')}
        date={dispute.resolvedAt ? formatDate(dispute.resolvedAt) : undefined}
        src={correctionPdf.src}
        loading={correctionPdf.loading}
        error={correctionPdf.error}
        onDownload={fixturesEnabled() ? () => toast.info(t('buyer.invoice.downloading'), { duration: 3000 }) : undefined}
      />
    </DetailPage>
  );
}

function DisputeBanner({ dispute }: { dispute: BuyerDispute }) {
  const { t } = useTranslation();
  const resolved = RESOLVED.has(dispute.status);
  return (
    <Notice align='center'
      tone={resolved ? 'success' : 'info'}
      title={t(`buyer.dispute.banner.${dispute.status}.title`)}
      description={t(`buyer.dispute.banner.${dispute.status}.description`, {
        number: dispute.correctionNumber ?? '',
        amount: formatMoney(dispute.resolutionGross ?? dispute.claimGross),
      })}
    />
  );
}

type T = (key: string, options?: Record<string, unknown>) => string;

function timelineSteps(d: BuyerDispute, t: T): TimelineStep[] {
  const resolved = RESOLVED.has(d.status);
  const replied = Boolean(d.sellerStatement) || d.status !== 'OPEN';
  const sellerShort = d.sellerName.split(' ')[0];
  const sellerAt = new Date(Date.parse(d.openedAt) + 2.4 * HOUR).toISOString();
  const reviewAt = new Date(Date.parse(d.openedAt) + 19 * HOUR).toISOString();
  const decision = t(`buyer.dispute.timeline.decisions.${d.status}`, { defaultValue: '' });
  const settledLabel = d.status === 'RESOLVED_CREDIT' ? 'credit' : d.status === 'RESOLVED_REFUND' ? 'refund' : 'accepted';
  const settledMeta =
    d.status === 'RESOLVED_CREDIT'
      ? `${d.correctionNumber ?? ''} · ${formatMoney(`-${d.resolutionGross ?? d.claimGross}`)}`
      : d.status === 'RESOLVED_REFUND'
        ? `•••• 4242 · ${formatMoney(d.resolutionGross ?? d.claimGross)}`
        : '';
  const moderator = t('buyer.dispute.timeline.moderator', { name: d.moderator ?? '—' });
  return [
    { key: 'opened', label: t('buyer.dispute.timeline.opened'), state: 'Done', meta: `${formatDateTime(d.openedAt)} · ${d.messages.find((m) => m.role === 'buyer')?.author ?? ''}` },
    {
      key: 'seller',
      label: t('buyer.dispute.timeline.sellerReply'),
      state: replied ? 'Done' : 'Current',
      meta: replied
        ? `${formatDateTime(sellerAt)} · ${sellerShort}${d.sellerStatement ? `: „${d.sellerStatement}”` : ''}`
        : t('buyer.dispute.timeline.awaitingSeller'),
    },
    {
      key: 'review',
      label: t('buyer.dispute.timeline.review'),
      state: resolved ? 'Done' : d.status === 'UNDER_REVIEW' ? 'Current' : 'Future',
      meta: d.status === 'OPEN' ? undefined : `${formatDateTime(reviewAt)} · ${moderator}`,
    },
    {
      key: 'resolved',
      label: t('buyer.dispute.timeline.resolved'),
      state: resolved ? 'Done' : 'Future',
      meta: resolved && d.resolvedAt ? `${formatDateTime(d.resolvedAt)} · ${t('buyer.dispute.timeline.decision', { decision })}` : undefined,
    },
    {
      key: 'settled',
      label: t(`buyer.dispute.timeline.${resolved ? settledLabel : 'credit'}`),
      state: resolved ? 'Done' : 'Future',
      meta: resolved && d.resolvedAt ? [formatDateTime(new Date(Date.parse(d.resolvedAt) + 60 * 1000)), settledMeta].filter(Boolean).join(' · ') : undefined,
    },
  ];
}

function Messages({ messages }: { messages: DisputeMessage[] }) {
  const { t } = useTranslation();
  return (
    <Section title={t('buyer.dispute.messages.title')} contentClassName='pt-1'>
      {messages.length ? (
        <ul className='flex flex-col' aria-label={t('buyer.dispute.messages.title')}>
          {messages.map((m) => {
            const Icon = ROLE_ICON[m.role];
            return (
              <li key={m.id} className='flex items-start gap-3 border-b border-border py-3 last:border-b-0'>
                <span className='flex shrink-0 rounded-md bg-muted p-2 text-muted-foreground'>
                  <Icon aria-hidden className='size-4' />
                </span>
                <span className='flex min-w-0 flex-1 flex-col gap-0.5'>
                  <span className='type-body-strong text-foreground'>{`${m.author} · ${t(`buyer.dispute.messages.roles.${m.role}`)}`}</span>
                  <span className='type-caption text-muted-foreground'>{m.text}</span>
                </span>
                <time dateTime={m.at} className='type-body-strong shrink-0 tabular-nums'>
                  {`${formatDayMonth(m.at)}, ${formatTime(m.at)}`}
                </time>
              </li>
            );
          })}
        </ul>
      ) : (
        <EmptyState size='inline' title={t('buyer.dispute.messages.empty')} />
      )}
    </Section>
  );
}
