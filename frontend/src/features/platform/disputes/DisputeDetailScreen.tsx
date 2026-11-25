import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Clock, Gavel, Map, PenLine, UserCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isDisputeOpen, useAssignDisputeMutation, useDisputeQuery } from '@/api/disputes/queries';
import type { Dispute } from '@/api/disputes/types';
import { isApiError } from '@/api/http';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Separator } from '@/components/ui/separator';
import { PodDialog } from '@/features/buyer/order/PodDialog';
import { HintBox, Notice } from '@/features/buyer/shared/Notice';
import { useMinuteTick } from '@/features/platform/common/sla';
import { useAuth } from '@/hooks/useAuthContext';
import { useCan } from '@/lib/access';
import { formatDate, formatDateTime, formatMoney, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

import { DisputeStatusChip } from './dispute-ui';
import { ResolveDisputeDialog } from './ResolveDisputeDialog';

/** "1 d 22 h 14 min" (Figma SCR-724 SLA card). */
function slaCountdown(ms: number) {
  const minutes = Math.max(0, Math.floor(ms / 60000));
  const d = Math.floor(minutes / 1440);
  const h = Math.floor((minutes % 1440) / 60);
  const m = minutes % 60;
  return [d ? `${d} d` : null, `${h} h`, `${m} min`].filter(Boolean).join(' ');
}

/** DLG-107 (buyer PodDialog) reads `number`, `shipment` and `pod` of an order — adapt the dispute evidence. */
function podOrder(d: Dispute): PurchaseOrder | null {
  const e = d.delivery;
  if (!e) return null;
  return {
    number: d.orderNumber,
    shipment: { number: e.shipmentNumber, trip: e.trip, driver: e.driver, deliveredAt: e.podAt, receivedBy: e.signedBy },
    pod: {
      receivedBy: e.signedBy,
      signatureName: e.signedBy,
      signaturePath: e.signaturePath,
      at: e.podAt,
      gps: `${e.gpsDistanceM} m`,
      seal: e.seal,
      handlingUnits: e.handlingUnits,
      photos: e.photos,
      shortage: e.podNote,
    },
  } as PurchaseOrder;
}

/** SCR-724 Spór — rozstrzygnięcie (Figma 95:2766; S1 OPEN 132:61642, S2 UNDER_REVIEW 132:61876, S3 resolved 132:62110) + DLG-721. */
export function DisputeDetailScreen({ disputeId }: { disputeId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { user } = useAuth();
  const query = useDisputeQuery(disputeId);
  const assign = useAssignDisputeMutation();
  const resolveDialog = useUrlDialog('DLG-721');
  const podDialog = useUrlDialog('DLG-107');
  const canResolve = useCan('dispute.resolve');
  const now = useMinuteTick();
  const dispute = query.data;
  const backToQueue = () => void navigate({ to: '/admin/disputes' });

  const back = (
    <Link to='/admin/disputes' className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}>
      <ArrowLeft aria-hidden />
      {t('admin.disputes.detail.back')}
    </Link>
  );

  if (!dispute) {
    const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
    const state = notFound
      ? ({
          type: 'notFound',
          title: t('admin.disputes.detail.notFoundTitle'),
          description: t('admin.disputes.detail.notFoundDescription', { id: disputeId }),
          onBack: backToQueue,
        } as const)
      : query.isError
        ? ({
            type: 'error',
            title: t('admin.disputes.detail.loadError'),
            correlationId: isApiError(query.error) ? query.error.correlationId : null,
            onRetry: () => void query.refetch(),
          } as const)
        : ({ type: 'loading' } as const);
    return (
      <DetailPage header={{ title: t('admin.disputes.detail.title', { number: disputeId }), eyebrow: back }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const open = isDisputeOpen(dispute);
  const pod = podOrder(dispute);
  const line = dispute.invoice.line;
  const takeOver = async () => {
    try {
      await assign.mutateAsync({ disputeId: dispute.id, assignee: user ? `${user.firstName} ${user.lastName}`.trim() : 'Moderator' });
      toast.success(t('admin.disputes.detail.toastTaken'), { description: dispute.number });
    } catch {
      toast.error(t('admin.platform.errors.saveTitle'), { onRetry: () => void takeOver() });
    }
  };

  const banner =
    dispute.status === 'OPEN' ? (
      <Notice tone='info' title={t('admin.disputes.detail.banner.statusOpen')} description={t('admin.disputes.detail.banner.openDescription')} />
    ) : dispute.status === 'UNDER_REVIEW' ? (
      <Notice
        tone='info'
        title={t('admin.disputes.detail.banner.statusReview')}
        description={t('admin.disputes.detail.banner.reviewDescription', { name: dispute.assignee ?? '—' })}
      />
    ) : dispute.resolution ? (
      <Notice
        tone='success'
        title={t('admin.disputes.detail.banner.resolved')}
        description={t(`admin.disputes.detail.banner.resolved_${dispute.resolution.decision}`, {
          amount: formatMoney(dispute.resolution.amount),
          date: formatDate(dispute.resolution.resolvedAt),
          creditNote: dispute.resolution.creditNoteNumber ?? '',
        })}
      />
    ) : null;

  const correction = dispute.resolution && dispute.resolution.decision !== 'ACCEPT' ? dispute.resolution.amount : dispute.claimAmount;
  const remaining = dispute.paymentWindowEndsAt ? new Date(dispute.paymentWindowEndsAt).getTime() - now : null;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('admin.disputes.detail.title', { number: dispute.number }),
          status: <DisputeStatusChip dispute={dispute} size='md' withOverdue={false} />,
          meta: `${dispute.orderNumber} · ${dispute.buyer.name} ↔ ${dispute.seller.name}`,
          actions: (
            <>
              {open && canResolve && dispute.status === 'OPEN' ? (
                <Button variant='outline' disabled={assign.isPending} onClick={() => void takeOver()}>
                  <UserCheck aria-hidden />
                  {t('admin.disputes.detail.takeOver')}
                </Button>
              ) : null}
              {pod ? (
                <Button variant='outline' onClick={podDialog.openDialog}>
                  <PenLine aria-hidden />
                  {t('admin.disputes.detail.pod')}
                </Button>
              ) : null}
              {open && canResolve ? (
                <Button onClick={resolveDialog.openDialog}>
                  <Gavel aria-hidden />
                  {t('admin.disputes.detail.resolve')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={banner}
        aside={
          <>
            <Section title={dispute.resolution ? t('admin.disputes.detail.correctionDone') : t('admin.disputes.detail.correction')}>
              <KeyValueList
                items={[
                  { id: 'inv', label: t('admin.disputes.detail.invoice'), value: dispute.invoice.number, mono: true },
                  { id: 'line', label: t('admin.disputes.detail.line'), value: line.name },
                  { id: 'qty', label: t('admin.disputes.detail.quantity'), value: `${formatNumber(line.quantity)} szt. × ${formatMoney(line.unitPriceNet)}` },
                  { id: 'net', label: t('admin.disputes.detail.net'), value: formatMoney(line.net) },
                  { id: 'vat', label: t('admin.disputes.detail.vat', { rate: line.vatRate }), value: formatMoney(line.vat) },
                  ...(dispute.resolution?.creditNoteNumber
                    ? [{ id: 'fk', label: t('admin.disputes.detail.creditNote'), value: dispute.resolution.creditNoteNumber, mono: true }]
                    : []),
                ]}
              />
              <Separator className='my-2' />
              <KeyValueList
                items={[
                  {
                    id: 'gross',
                    label: t('admin.disputes.detail.grossCorrection'),
                    value: <span className='type-body-lg-strong'>{dispute.resolution?.decision === 'ACCEPT' ? formatMoney('0') : `−${formatMoney(correction)}`}</span>,
                  },
                ]}
              />
            </Section>
            <Section title={t('admin.disputes.detail.sla')}>
              <div className='flex flex-col gap-3'>
                {open && remaining !== null ? (
                  <p className='flex w-fit flex-wrap items-center gap-2 rounded-md border border-border bg-muted px-3 py-1.5'>
                    <Clock aria-hidden className='size-4 text-muted-foreground' />
                    <span className='type-mono-strong'>{slaCountdown(remaining)}</span>
                    <span className='type-caption text-muted-foreground'>{t('admin.disputes.detail.paymentWindow')}</span>
                  </p>
                ) : null}
                <p className='type-caption text-muted-foreground'>
                  {open
                    ? t('admin.disputes.detail.deadline', { date: formatDateTime(dispute.slaDueAt) })
                    : t('admin.disputes.detail.resolvedAt', { date: formatDateTime(dispute.resolution?.resolvedAt ?? dispute.slaDueAt), name: dispute.resolution?.resolvedBy ?? '' })}
                </p>
              </div>
            </Section>
            <HintBox>{t('admin.disputes.detail.hint')}</HintBox>
          </>
        }
        asideLabel={t('admin.disputes.detail.correction')}
      >
        <div className='grid min-w-0 gap-6 md:grid-cols-2'>
          <Section title={t('admin.disputes.detail.buyer', { name: dispute.buyer.name })}>
            <p className='type-body mb-3'>„{dispute.buyerStatement}”</p>
            <KeyValueList
              items={[
                { id: 'claim', label: t('admin.disputes.detail.claim'), value: `${formatNumber(dispute.claimQuantity)} szt. · ${formatMoney(dispute.claimAmount)}` },
                { id: 'ev', label: t('admin.disputes.detail.evidence'), value: t('admin.disputes.detail.photos', { count: dispute.buyerPhotos }) },
              ]}
            />
          </Section>
          <Section title={t('admin.disputes.detail.seller', { name: dispute.seller.name })}>
            {dispute.sellerStatement ? (
              <>
                <p className='type-body mb-3'>„{dispute.sellerStatement}”</p>
                <KeyValueList
                  items={[
                    {
                      id: 'prop',
                      label: t('admin.disputes.detail.proposal'),
                      value: dispute.sellerProposal ? t(`admin.disputes.detail.proposals.${dispute.sellerProposal}`) : '—',
                    },
                    { id: 'ev', label: t('admin.disputes.detail.evidence'), value: dispute.sellerEvidence ?? '—' },
                  ]}
                />
              </>
            ) : (
              <p className='type-body text-muted-foreground'>{t('admin.disputes.detail.sellerPending')}</p>
            )}
          </Section>
        </div>
        {dispute.delivery ? (
          <Section title={t('admin.disputes.detail.deliveryEvidence')}>
            <KeyValueList
              items={[
                { id: 'pod', label: t('admin.disputes.detail.podAt'), value: t('admin.disputes.detail.podValue', { date: formatDateTime(dispute.delivery.podAt), name: dispute.delivery.signedBy }) },
                ...(dispute.delivery.podNote ? [{ id: 'note', label: t('admin.disputes.detail.podNote'), value: dispute.delivery.podNote }] : []),
                {
                  id: 'seal',
                  label: t('admin.disputes.detail.seal'),
                  value: `${dispute.delivery.seal} · ${dispute.delivery.sealIntact ? t('admin.disputes.detail.sealIntact') : t('admin.disputes.detail.sealBroken')}`,
                },
                { id: 'gps', label: t('admin.disputes.detail.gps'), value: t('admin.disputes.detail.gpsValue', { meters: dispute.delivery.gpsDistanceM }) },
                { id: 'trip', label: t('admin.disputes.detail.trip'), value: `${dispute.delivery.trip} · ${dispute.delivery.driver}` },
              ]}
            />
            <div className='mt-4 flex flex-wrap gap-2'>
              <Button variant='outline' onClick={podDialog.openDialog}>
                <PenLine aria-hidden />
                {t('admin.disputes.detail.pod')}
              </Button>
              <Button variant='ghost' disabled title={t('admin.disputes.detail.trackingHint')}>
                <Map aria-hidden />
                {t('admin.disputes.detail.tracking')}
              </Button>
            </div>
          </Section>
        ) : null}
      </DetailPage>
      {open && canResolve ? (
        <ResolveDisputeDialog dispute={dispute} open={resolveDialog.open} onOpenChange={resolveDialog.onOpenChange} onDone={backToQueue} />
      ) : null}
      {pod ? <PodDialog order={pod} open={podDialog.open} onOpenChange={podDialog.onOpenChange} /> : null}
    </>
  );
}

