import { Link, useNavigate } from '@tanstack/react-router';
import {
  CircleCheck,
  CircleDashed,
  CircleX,
  ClipboardList,
  Clock,
  Columns2,
  Eye,
  FastForward,
  Gavel,
  Inbox,
  MessagesSquare,
  Send,
  Store,
  TimerOff,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  bidLandedTotal,
  canCloseRfqEarly,
  coveredLines,
  lineBidCount,
  useAnswerRfqQuestionMutation,
  useBuyerRfqQuery,
  useCancelRfqMutation,
  useCloseRfqEarlyMutation,
  type BuyerBid,
  type BuyerRfq,
  type BuyerRfqLine,
  type BuyerRfqQuestion,
} from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { OrderTimeline, type TimelineStep } from '@/components/domain/orders/OrderTimeline';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import {
  EMPTY_VALUE,
  formatDateTime,
  formatMoney,
  formatQuantity,
  formatTime,
  formatWeekdayDate,
} from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';


import { canCompare, rfqErrorCopy, rfqPageState } from './shared';

const shortDateTime = (iso: string | null | undefined) => (iso ? formatDateTime(iso).replace(/\.\d{4}/, '') : EMPTY_VALUE);

/** SCR-118 Zapytanie — przebieg (PF-02 steps 8, 14). 84: .01 → SCR-119, .02 → DLG-114, .03 → SCR-120, .04 → DLG-113. */
export function RequestDetailScreen({ requestId }: { requestId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerRfqQuery(requestId);
  const closeDemo = useCloseRfqEarlyMutation();
  const cancelDialog = useUrlDialog('DLG-113');
  const answerDialog = useUrlDialog('DLG-114');
  const [questionId, setQuestionId] = React.useState<string | null>(null);
  const rfq = query.data ?? null;
  const state = rfqPageState(query, t, () => navigate({ to: '/buyer/requests' }));

  const lineColumns = React.useMemo<DataTableColumn<BuyerRfqLine>[]>(
    () => [
      {
        id: 'product',
        header: t('buyer.rfq.lines.table.product'),
        meta: { label: t('buyer.rfq.lines.table.product'), mobile: 'title' },
        cell: ({ row }) => <span className='block max-w-[260px] truncate'>{row.original.name}</span>,
      },
      {
        id: 'quantity',
        header: t('buyer.rfq.lines.table.quantity'),
        meta: { label: t('buyer.rfq.lines.table.quantity'), width: '120px' },
        cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit),
      },
      {
        id: 'target',
        header: t('buyer.rfq.lines.table.target'),
        meta: { label: t('buyer.rfq.lines.table.target'), width: '140px', type: 'number' },
        cell: ({ row }) => (row.original.targetPrice ? formatMoney(row.original.targetPrice) : EMPTY_VALUE),
      },
      {
        id: 'bids',
        header: t('buyer.rfq.detail.bidsColumn'),
        meta: { label: t('buyer.rfq.detail.bidsColumn'), width: '90px', type: 'number', mobile: 'trailing' },
        cell: ({ row }) => (rfq ? lineBidCount(rfq.bids, row.original.id) : 0),
      },
    ],
    [t, rfq],
  );

  if (!rfq) {
    return <DetailPage header={{ eyebrow: <BackLink to='/buyer/requests'>{t('buyer.rfq.list.title')}</BackLink>, title: state?.type === 'notFound' ? t('buyer.rfq.common.notFound') : '…' }} state={state}>{null}</DetailPage>;
  }

  const param = { requestId: rfq.number };
  const active = rfq.status === 'PUBLISHED' || rfq.status === 'CLOSED' || rfq.status === 'NEGOTIATING';
  const covered = coveredLines(rfq);
  const unanswered = rfq.questions.filter((q) => !q.answer);
  const earlyAward = rfq.status === 'PUBLISHED' && rfq.earlyAward && covered === rfq.lines.length;
  const deadlineText = rfq.deadline ? `${formatWeekdayDate(rfq.deadline)}, ${formatTime(rfq.deadline)}` : EMPTY_VALUE;
  const pricesHidden = rfq.status === 'PUBLISHED';
  const openAnswer = (question: BuyerRfqQuestion) => {
    setQuestionId(question.id);
    answerDialog.openDialog();
  };
  const question = rfq.questions.find((q) => q.id === questionId) ?? unanswered[0] ?? null;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: <BackLink to='/buyer/requests'>{t('buyer.rfq.list.title')}</BackLink>,
          title: rfq.title,
          status: <StatusChip machine='rfq' status={rfq.status} size='md' label={t(`buyer.rfq.status.${rfq.status}`)} />,
          meta: [
            rfq.number,
            rfq.publishedAt ? t('buyer.rfq.detail.publishedAt', { date: formatDateTime(rfq.publishedAt) }) : null,
            t(`buyer.rfq.detail.reach.${rfq.scope}`, { count: rfq.reachCount }),
          ]
            .filter(Boolean)
            .join(' · '),
          actions: (
            <>
              {active ? (
                <Button variant='ghost' onClick={cancelDialog.openDialog}>
                  <CircleX aria-hidden />
                  {t('buyer.rfq.detail.cancel')}
                </Button>
              ) : null}
              {rfq.status === 'PUBLISHED' && rfq.earlyAward ? (
                <Button variant='outline' disabled={!earlyAward} onClick={() => navigate({ to: '/buyer/requests/$requestId/award', params: param })}>
                  <Gavel aria-hidden />
                  {t('buyer.rfq.detail.earlyAward')}
                </Button>
              ) : null}
              {rfq.status === 'AWARDED' ? (
                <Link to='/buyer/requests/$requestId/result' params={param} className={buttonVariants()}>
                  <Gavel aria-hidden />
                  {t('buyer.rfq.detail.result')}
                </Link>
              ) : rfq.status !== 'CANCELLED' ? (
                <Button disabled={!canCompare(rfq)} onClick={() => navigate({ to: '/buyer/requests/$requestId/compare', params: param })}>
                  <Columns2 aria-hidden />
                  {t(rfq.status === 'PUBLISHED' ? 'buyer.rfq.detail.compareAfter' : 'buyer.rfq.detail.compare')}
                </Button>
              ) : null}
            </>
          ),
        }}
        state={state}
        above={<StatusBanner rfq={rfq} />}
        asideLabel={t('buyer.rfq.detail.questions.title')}
        aside={
          <>
            <Section title={t('buyer.rfq.detail.questions.title')} contentClassName='flex flex-col gap-4'>
              {rfq.questions.length === 0 ? (
                <p className='type-body text-muted-foreground'>{t('buyer.rfq.detail.questions.empty')}</p>
              ) : (
                <ul className='flex flex-col divide-y divide-border'>
                  {rfq.questions.map((q) => {
                    const lineIndex = q.lineId ? rfq.lines.findIndex((l) => l.id === q.lineId) : -1;
                    return (
                      <li key={q.id} className='flex items-start gap-3 py-3 first:pt-0 last:pb-0'>
                        <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                          <MessagesSquare aria-hidden className='size-4' />
                        </span>
                        <div className='flex min-w-0 flex-1 flex-col gap-0.5'>
                          <span className='type-body-strong text-foreground'>
                            {q.author}: „{q.text}”
                          </span>
                          <span className='type-caption text-muted-foreground'>
                            {[
                              q.askedAt ? shortDateTime(q.askedAt) : null,
                              lineIndex >= 0 ? t('buyer.rfq.detail.questions.line', { n: lineIndex + 1 }) : t('buyer.rfq.detail.questions.allLines'),
                              q.answer ? t('buyer.rfq.detail.questions.answer', { answer: q.answer }) : null,
                            ]
                              .filter(Boolean)
                              .join(' · ')}
                          </span>
                          <span className='mt-1 flex flex-wrap items-center gap-2'>
                            {q.answer ? (
                              <StatusChip tone='success' icon={CircleCheck} label={t('buyer.rfq.detail.questions.answered')} />
                            ) : (
                              <StatusChip tone='warning' icon={Clock} label={t('buyer.rfq.detail.questions.unanswered')} />
                            )}
                            {!q.answer && active ? (
                              <Button variant='link' size='sm' className='h-auto w-fit p-0' onClick={() => openAnswer(q)}>
                                {t('buyer.rfq.detail.questions.reply')}
                              </Button>
                            ) : null}
                          </span>
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
              {unanswered.length && active ? (
                <Button variant='outline' className='w-fit' onClick={() => openAnswer(unanswered[0]!)}>
                  <Send aria-hidden />
                  {t('buyer.rfq.detail.questions.answerCta')}
                </Button>
              ) : null}
            </Section>
            <Section title={t('buyer.rfq.detail.timeline.title')}>
              <OrderTimeline steps={timelineSteps(rfq, t)} />
            </Section>
          </>
        }
      >
        {rfq.status === 'PUBLISHED' && rfq.deadline ? (
          <CountdownTimer deadline={rfq.deadline} label={t('buyer.rfq.detail.countdown', { date: deadlineText })} className='w-fit' />
        ) : rfq.status === 'NEGOTIATING' && rfq.counter ? (
          <CountdownTimer deadline={rfq.counter.dueAt} label={t('buyer.rfq.detail.counterCountdown', { seller: rfq.counter.sellerName })} className='w-fit' />
        ) : null}
        <KpiGrid columns={3} label={t('buyer.rfq.detail.kpi.label')}>
          <KpiCard
            label={t('buyer.rfq.detail.kpi.bids')}
            icon={Inbox}
            value={rfq.bids.length}
            delta={{ value: '', direction: 'up' }}
            comparison={t(pricesHidden ? 'buyer.rfq.detail.kpi.bidsHidden' : 'buyer.rfq.detail.kpi.bidsVisible')}
          />
          <KpiCard
            label={t('buyer.rfq.detail.kpi.coverage')}
            icon={ClipboardList}
            value={t('buyer.rfq.common.of', { count: covered, total: rfq.lines.length })}
            delta={{ value: '', direction: covered === rfq.lines.length ? 'up' : 'down' }}
            comparison={t('buyer.rfq.detail.kpi.coverageHint', { count: Math.min(...rfq.lines.map((l) => lineBidCount(rfq.bids, l.id))) })}
          />
          <KpiCard
            label={t('buyer.rfq.detail.kpi.questions')}
            icon={MessagesSquare}
            value={unanswered.length}
            delta={{ value: '', direction: unanswered.length ? 'down' : 'up' }}
            comparison={t(unanswered.length ? 'buyer.rfq.detail.kpi.questionsWaiting' : 'buyer.rfq.detail.kpi.questionsNone')}
          />
        </KpiGrid>
        <Section title={t('buyer.rfq.detail.lines')}>
          <DataTable label={t('buyer.rfq.lines.table.label')} columns={lineColumns} data={rfq.lines} getRowId={(l) => l.id} density='compact' />
        </Section>
        <Section title={t('buyer.rfq.detail.bids.title')} description={t(pricesHidden ? 'buyer.rfq.detail.bids.hidden' : 'buyer.rfq.detail.bids.visible')}>
          {rfq.bids.length === 0 ? (
            <p className='type-body text-muted-foreground'>{t('buyer.rfq.detail.bids.empty')}</p>
          ) : (
            <ul className='flex flex-col divide-y divide-border'>
              {rfq.bids.map((bid) => (
                <BidRow key={bid.id} rfq={rfq} bid={bid} showTotal={!pricesHidden} />
              ))}
            </ul>
          )}
        </Section>
        {canCloseRfqEarly(rfq) ? (
          <Notice align='center'
            tone='neutral'
            title={t('buyer.rfq.detail.demo.title')}
            description={t('buyer.rfq.detail.demo.description')}
            action={
              <Button size='sm' variant='outline' loading={closeDemo.isPending} onClick={() => closeDemo.mutate(rfq.id)}>
                <FastForward aria-hidden />
                {t('buyer.rfq.detail.demo.close')}
              </Button>
            }
          />
        ) : null}
      </DetailPage>
      <CancelRequestDialog rfq={rfq} open={cancelDialog.open} onOpenChange={cancelDialog.onOpenChange} />
      <AnswerQuestionDialog rfq={rfq} question={question} open={answerDialog.open && Boolean(question)} onOpenChange={answerDialog.onOpenChange} />
    </>
  );
}

/** State banners of SCR-118 (S: PUBLISHED / CLOSED / NEGOTIATING / AWARDED / CANCELLED). */
function StatusBanner({ rfq }: { rfq: BuyerRfq }) {
  const { t } = useTranslation();
  const deadline = rfq.deadline ? formatDateTime(rfq.deadline) : EMPTY_VALUE;
  switch (rfq.status) {
    case 'PUBLISHED':
      return (
        <Notice tone='success' layout='banner' title={t('buyer.rfq.detail.banner.published.title')}>
          {t('buyer.rfq.detail.banner.published.text', { date: deadline })}
        </Notice>
      );
    case 'CLOSED':
      return (
        <Notice tone='info' layout='banner' title={t('buyer.rfq.detail.banner.closed.title')}>
          {t(rfq.bids.length ? 'buyer.rfq.detail.banner.closed.text' : 'buyer.rfq.detail.banner.closed.noBids')}
        </Notice>
      );
    case 'NEGOTIATING':
      return (
        <Notice tone='info' layout='banner' title={t('buyer.rfq.detail.banner.negotiating.title')}>
          {t('buyer.rfq.detail.banner.negotiating.text', { seller: rfq.counter?.sellerName ?? '' })}
        </Notice>
      );
    case 'AWARDED':
      return (
        <Notice tone='success' layout='banner' title={t('buyer.rfq.detail.banner.awarded.title')}>
          {t('buyer.rfq.detail.banner.awarded.text', { count: rfq.award?.orderIds.length ?? 0, number: rfq.number })}
        </Notice>
      );
    case 'CANCELLED':
      return (
        <Notice tone='warning' layout='banner' icon={TriangleAlert} title={t('buyer.rfq.detail.banner.cancelled.title')}>
          {t('buyer.rfq.detail.banner.cancelled.text')}
        </Notice>
      );
    default:
      return null;
  }
}

function BidRow({ rfq, bid, showTotal }: { rfq: BuyerRfq; bid: BuyerBid; showTotal: boolean }) {
  const { t } = useTranslation();
  const quoted = rfq.lines.filter((l) => bid.lines.some((bl) => bl.rfqLineId === l.id && bl.quantity > 0)).length;
  const partial = quoted < rfq.lines.length;
  const substitute = bid.lines.some((l) => l.substitute);
  return (
    <li className='flex items-center gap-3 py-3 first:pt-0 last:pb-0'>
      <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
        <Store aria-hidden className='size-4' />
      </span>
      <div className='flex min-w-0 flex-1 flex-col'>
        <span className='type-body-strong truncate text-foreground'>{bid.sellerName}</span>
        <span className='type-caption text-muted-foreground'>
          {[
            t('buyer.rfq.detail.bids.submitted', { date: shortDateTime(bid.submittedAt) }),
            t('buyer.rfq.detail.bids.lines', { count: quoted, total: rfq.lines.length }),
            substitute ? t('buyer.rfq.detail.bids.substitute') : null,
            showTotal ? t('buyer.rfq.detail.bids.landed', { amount: formatMoney(bidLandedTotal(bid)) }) : null,
          ]
            .filter(Boolean)
            .join(' · ')}
        </span>
      </div>
      {bid.expired ? (
        <StatusChip tone='muted' icon={TimerOff} label={t('buyer.rfq.detail.bids.state.expired')} />
      ) : bid.status === 'REJECTED' ? (
        <StatusChip machine='bid' status='REJECTED' />
      ) : bid.status === 'ACCEPTED' || bid.status === 'PARTIALLY_ACCEPTED' ? (
        <StatusChip machine='bid' status={bid.status} />
      ) : partial ? (
        <StatusChip tone='warning' icon={CircleDashed} label={t('buyer.rfq.detail.bids.state.partial')} />
      ) : (
        <StatusChip tone='success' icon={CircleCheck} label={t('buyer.rfq.detail.bids.state.submitted')} />
      )}
    </li>
  );
}

function timelineSteps(rfq: BuyerRfq, t: (key: string, options?: Record<string, unknown>) => string): TimelineStep[] {
  const stage = rfq.status === 'DRAFT' ? -1 : rfq.status === 'PUBLISHED' ? 0 : rfq.status === 'AWARDED' ? 2 : 1;
  const cancelled = rfq.status === 'CANCELLED';
  const state = (index: number): TimelineStep['state'] => (cancelled && index > 0 ? 'Future' : stage > index ? 'Done' : stage === index ? 'Current' : 'Future');
  const steps: TimelineStep[] = [
    { key: 'draft', label: t('buyer.rfq.detail.timeline.draft'), state: 'Done', meta: shortDateTime(rfq.createdAt) },
    { key: 'published', label: t('buyer.rfq.detail.timeline.published'), state: rfq.publishedAt ? 'Done' : 'Future', meta: rfq.publishedAt ? shortDateTime(rfq.publishedAt) : undefined },
    {
      key: 'collecting',
      label: t('buyer.rfq.detail.timeline.collecting'),
      state: cancelled ? 'Future' : state(0),
      meta: rfq.deadline ? t('buyer.rfq.detail.timeline.until', { date: shortDateTime(rfq.deadline) }) : undefined,
    },
    { key: 'comparing', label: t('buyer.rfq.detail.timeline.comparing'), state: state(1), meta: rfq.counter ? t('buyer.rfq.detail.timeline.counter', { seller: rfq.counter.sellerName }) : undefined },
    { key: 'award', label: t('buyer.rfq.detail.timeline.award'), state: rfq.status === 'AWARDED' ? 'Done' : 'Future', meta: rfq.award ? shortDateTime(rfq.award.at) : undefined },
  ];
  if (cancelled) steps.push({ key: 'cancelled', label: t('buyer.rfq.detail.timeline.cancelled'), state: 'Failed', meta: rfq.cancel ? shortDateTime(rfq.cancel.at) : undefined });
  return steps;
}

const CANCEL_REASONS = ['planChanged', 'budget', 'noGoodBids', 'duplicate', 'other'] as const;

/** DLG-113 Anuluj zapytanie. 84: .01 Anuluj zapytanie → toast, .02 Nie anuluj. */
function CancelRequestDialog({ rfq, open, onOpenChange }: { rfq: BuyerRfq; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const cancel = useCancelRfqMutation();
  const [reason, setReason] = React.useState('');
  const [message, setMessage] = React.useState('');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setReason('');
      setMessage('');
      setTouched(false);
      cancel.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const sellers = rfq.bids.map((b) => b.sellerName.split(' ')[0]);
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.cancelDialog.title')}
      description={t('buyer.rfq.cancelDialog.description', { number: rfq.number, bids: t('buyer.rfq.cancelDialog.bids', { count: rfq.bids.length }) })}
      submitLabel={
        <>
          <CircleX aria-hidden />
          {t('buyer.rfq.cancelDialog.submit')}
        </>
      }
      cancelLabel={t('buyer.rfq.cancelDialog.keep')}
      destructive
      submitting={cancel.isPending}
      error={rfqErrorCopy(t, cancel.error)}
      onSubmit={() => {
        setTouched(true);
        if (!reason) return;
        cancel.mutate(
          { rfqId: rfq.id, reason, message: message.trim() },
          {
            onSuccess: () => {
              toast.success(t('buyer.rfq.cancelDialog.done'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <Field label={t('buyer.rfq.cancelDialog.reason')} required error={touched && !reason ? t('buyer.rfq.cancelDialog.reasonRequired') : undefined}>
        <Select value={reason} onValueChange={setReason}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue placeholder={t('buyer.rfq.cancelDialog.reasonPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {CANCEL_REASONS.map((r) => (
              <SelectItem key={r} value={r}>
                {t(`buyer.rfq.cancelDialog.reasons.${r}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('buyer.rfq.cancelDialog.message')}>
        <CountedTextarea maxLength={500} value={message} onChange={(e) => setMessage(e.target.value)} />
      </Field>
      <Notice align='center'
        tone='warning'
        className='items-start'
        title={t('buyer.rfq.cancelDialog.warningTitle')}
        description={sellers.length ? t('buyer.rfq.cancelDialog.warningText', { sellers: sellers.join(', ') }) : t('buyer.rfq.cancelDialog.warningNoBids')}
      />
    </FormDialog>
  );
}

/** DLG-114 Pytanie sprzedawcy. 84: .01 Opublikuj odpowiedź → toast, .02 Anuluj. */
function AnswerQuestionDialog({
  rfq,
  question,
  open,
  onOpenChange,
}: {
  rfq: BuyerRfq;
  question: BuyerRfqQuestion | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const { t } = useTranslation();
  const answer = useAnswerRfqQuestionMutation();
  const [text, setText] = React.useState('');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setText('');
      setTouched(false);
    }
  }, [open, question?.id]);

  const line = question?.lineId ? rfq.lines.find((l) => l.id === question.lineId) : undefined;
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.answerDialog.title')}
      description={line ? t('buyer.rfq.answerDialog.descriptionLine', { name: line.name }) : t('buyer.rfq.answerDialog.description')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('buyer.rfq.answerDialog.submit')}
        </>
      }
      submitting={answer.isPending}
      error={rfqErrorCopy(t, answer.error)}
      onSubmit={() => {
        setTouched(true);
        if (!question || !text.trim()) return;
        answer.mutate(
          { rfqId: rfq.id, questionId: question.id, answer: text.trim() },
          {
            onSuccess: () => {
              toast.success(t('buyer.rfq.answerDialog.done'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <blockquote className='rounded-md bg-muted px-4 py-3 type-body text-foreground'>„{question?.text}”</blockquote>
      <Field label={t('buyer.rfq.answerDialog.answer')} required error={touched && !text.trim() ? t('buyer.rfq.answerDialog.required') : undefined}>
        <CountedTextarea maxLength={500} value={text} onChange={(e) => setText(e.target.value)} />
      </Field>
      <InfoNote icon={Eye}>{t('buyer.rfq.answerDialog.note')}</InfoNote>
    </FormDialog>
  );
}
