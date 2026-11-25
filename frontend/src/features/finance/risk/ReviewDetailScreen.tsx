import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { AlarmClock, ArrowLeft, Ban, Building2, Check, Clock, Scale, ShieldAlert, ShieldCheck, ShieldQuestion, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRiskReviewQuery, type RiskFactorRow, type RiskReview } from '@/api/finance';
import { fixtureScenario } from '@/api/fixture-scenario';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell, TextCell } from '@/components/data/DataTableCells';
import { RiskFactorList } from '@/components/domain/platform/RiskFactorList';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Notice } from '@/features/buyer/shared/Notice';
import { useMinuteTick } from '@/features/platform/common/sla';
import { useCan } from '@/lib/access';
import { formatDateTime, formatMoney, formatNip, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

import { IconList, IconListItem, useDuration } from '../common';

import { ApproveReviewDialog, RejectReviewDialog } from './ReviewDialogs';
import { isReviewOpen, reviewTiming } from './risk-review';

const TIER_CHIP = {
  A: ['success', ShieldCheck],
  B: ['success', ShieldCheck],
  C: ['warning', ShieldQuestion],
  D: ['danger', ShieldAlert],
} as const;

const signed = (n: number) => (n > 0 ? `+${formatNumber(n)}` : formatNumber(n));

const column = createColumnHelper<RiskFactorRow>();

/** SCR-606 Weryfikacja zamówienia (Figma 95:3865): score + factors, fired rules, buyer facts, SLA timer; DLG-603/604. */
export function ReviewDetailScreen({ reviewId }: { reviewId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useRiskReviewQuery(reviewId);
  const approveDialog = useUrlDialog('DLG-603');
  const rejectDialog = useUrlDialog('DLG-604');
  const canDecide = useCan('riskReview.decide');
  const backToQueue = () => void navigate({ to: '/admin/risk/reviews' });

  const back = (
    <Link to='/admin/risk/reviews' className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}>
      <ArrowLeft aria-hidden />
      {t('finance.risk.detail.back')}
    </Link>
  );

  const review = query.data;
  if (!review) {
    const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
    const state = notFound
      ? ({
          type: 'notFound',
          title: t('finance.risk.detail.notFoundTitle'),
          description: t('finance.risk.detail.notFoundDescription', { id: reviewId }),
          onBack: backToQueue,
        } as const)
      : query.isError
        ? ({
            type: 'error',
            title: t('finance.risk.detail.loadError'),
            correlationId: isApiError(query.error) ? query.error.correlationId : null,
            onRetry: () => void query.refetch(),
          } as const)
        : ({ type: 'loading' } as const);
    return (
      <DetailPage header={{ title: t('finance.risk.detail.title', { number: reviewId }), eyebrow: back }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const open = isReviewOpen(review) && canDecide;
  const [tone, TierIcon] = TIER_CHIP[review.buyer.tier];

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('finance.risk.detail.title', { number: review.orderNumber }),
          status: <StatusChip size='md' tone={tone} icon={TierIcon} label={t('finance.risk.detail.scoreChip', { tier: review.buyer.tier, score: review.buyer.score })} />,
          meta: t('finance.risk.detail.meta', { buyer: review.buyer.name, seller: review.sellerName, amount: formatMoney(review.amountGross) }),
          actions: (
            <>
              <Link to='/admin/companies/$companyId' params={{ companyId: review.buyer.companyId }} className={buttonVariants({ variant: 'ghost' })}>
                <Building2 aria-hidden />
                {t('finance.risk.detail.companyProfile')}
              </Link>
              <Button variant='outline' disabled={!open} onClick={rejectDialog.openDialog}>
                <Ban aria-hidden />
                {t('finance.risk.detail.reject')}
              </Button>
              <Button disabled={!open} onClick={approveDialog.openDialog}>
                <Check aria-hidden />
                {t('finance.risk.detail.approve')}
              </Button>
            </>
          ),
        }}
        above={<ReviewBanner review={review} />}
        aside={
          <>
            <RulesSection review={review} />
            <BuyerSection review={review} />
          </>
        }
        asideLabel={t('finance.risk.detail.buyer.title')}
        layoutClassName='lg:grid-cols-[minmax(0,1fr)_400px]'
      >
        <ScoreSection review={review} />
      </DetailPage>
      <ApproveReviewDialog review={review} open={approveDialog.open && open} onOpenChange={approveDialog.onOpenChange} onDone={backToQueue} />
      <RejectReviewDialog review={review} open={rejectDialog.open && open} onOpenChange={rejectDialog.onOpenChange} onDone={backToQueue} />
    </>
  );
}

/** Base: time left (inline Alert); S1 SLA exceeded / S2 auto-cancel close (Banner layout); decided → result. */
function ReviewBanner({ review }: { review: RiskReview }) {
  const { t } = useTranslation();
  const now = useMinuteTick();
  const duration = useDuration();
  if (!isReviewOpen(review)) {
    const approved = review.status === 'APPROVED';
    return (
      <Notice
        tone={approved ? 'success' : 'danger'}
        title={t(`finance.risk.detail.decided.${review.status as 'APPROVED' | 'REJECTED'}`, {
          date: review.decision ? formatDateTime(review.decision.at) : '',
          user: review.decision?.by ?? '',
        })}
        description={review.decision?.comment}
      />
    );
  }
  const timing = reviewTiming(review, now, fixtureScenario());
  if (timing.banner === 'sla') {
    return (
      <Alert tone='warning' layout='inline'>
        <TriangleAlert aria-hidden />
        <AlertTitle className='line-clamp-none'>{t('finance.risk.detail.sla.title', { time: duration(timing.slaRemainingMs) })}</AlertTitle>
        <AlertDescription>{t('finance.risk.detail.sla.description', { date: formatDateTime(timing.autoCancelAt) })}</AlertDescription>
      </Alert>
    );
  }
  const overdue = timing.banner === 'overdue';
  return (
    <Alert tone='warning' layout='banner' className='rounded-md'>
      <TriangleAlert aria-hidden />
      <AlertTitle className='line-clamp-none'>
        {overdue ? t('finance.risk.detail.sla.overdueTitle') : t('finance.risk.detail.sla.autoCancelTitle', { time: duration(timing.autoCancelRemainingMs) })}
      </AlertTitle>
      <AlertDescription>
        {overdue
          ? t('finance.risk.detail.sla.overdueDescription', { time: duration(timing.waitingMs) })
          : t('finance.risk.detail.sla.autoCancelDescription', { date: formatDateTime(timing.autoCancelAt) })}
      </AlertDescription>
    </Alert>
  );
}

function ScoreSection({ review }: { review: RiskReview }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<RiskFactorRow>[]>(
    () => [
      column.accessor('factor', {
        header: t('finance.risk.detail.score.factor'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title', label: t('finance.risk.detail.score.factor') },
      }),
      column.accessor('value', {
        header: t('finance.risk.detail.score.value'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '190px', mobile: 'subtitle', label: t('finance.risk.detail.score.value') },
      }),
      column.accessor('impact', {
        header: t('finance.risk.detail.score.impact'),
        cell: (info) => <NumberCell>{signed(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '90px', mobile: 'trailing', label: t('finance.risk.detail.score.impact') },
      }),
    ],
    [t]
  );
  return (
    <Section title={t('finance.risk.detail.score.title')} contentClassName='flex flex-col gap-3'>
      <RiskFactorList type='Buyer' score={review.buyer.score} factors={review.factors} className='max-w-none' />
      <DataTable
        label={t('finance.risk.detail.score.tableLabel')}
        columns={columns}
        data={review.factorRows}
        getRowId={(r) => r.factor}
        density='compact'
      />
    </Section>
  );
}

function RulesSection({ review }: { review: RiskReview }) {
  const { t } = useTranslation();
  return (
    <Section title={t('finance.risk.detail.rules.title')} contentClassName='pt-1'>
      <IconList label={t('finance.risk.detail.rules.title')}>
        {review.rules.map((rule) => (
          <IconListItem
            key={rule.code}
            icon={rule.severity === 'CRITICAL' ? Scale : AlarmClock}
            title={t('finance.risk.detail.rules.item', { code: rule.code, label: rule.label })}
            description={rule.detail}
            trailing={
              rule.severity === 'CRITICAL' ? (
                <StatusChip tone='danger' icon={TriangleAlert} label={t('finance.risk.detail.rules.CRITICAL')} />
              ) : (
                <StatusChip tone='warning' icon={Clock} label={t('finance.risk.detail.rules.HIGH')} />
              )
            }
          />
        ))}
      </IconList>
    </Section>
  );
}

function BuyerSection({ review }: { review: RiskReview }) {
  const { t } = useTranslation();
  const b = review.buyer;
  return (
    <Section title={t('finance.risk.detail.buyer.title')}>
      <KeyValueList
        items={[
          { label: t('finance.risk.detail.buyer.company'), value: b.name },
          { label: t('finance.risk.detail.buyer.nip'), value: formatNip(b.nip), mono: true },
          { label: t('finance.risk.detail.buyer.creditLimit'), value: formatMoney(b.creditLimit) },
          { label: t('finance.risk.detail.buyer.debt'), value: formatMoney(b.debt) },
          { label: t('finance.risk.detail.buyer.paymentMethod'), value: b.paymentMethod },
        ]}
      />
    </Section>
  );
}
