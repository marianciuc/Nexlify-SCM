import { useNavigate } from '@tanstack/react-router';
import { Check, Info, Lock, Pencil, Send, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { counterFinalPrice, counterInRange, counterOfferMargin, fromCents, toCents, marginPct, parseDecimalInput, useAnswerCounterMutation, useCounterOfferQuery, useSellerBidsQuery, type CounterAnswer, type CounterLine, type CounterLineAnswer } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { Field } from '@/components/forms/FormField';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { apiErrorCode } from '@/lib/api-error-copy';
import { formatDate, formatDayMonth, formatMoney, formatNumber, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { StateFrame } from '@/patterns/StateFrame';


interface AnswerState extends CounterLineAnswer {
  priceText: string;
}

const ANSWER_ICON = { ACCEPT: Check, NEW_PRICE: Pencil, REJECT: X } as const;
const ANSWER_TONE = { ACCEPT: 'text-status-success-fg', NEW_PRICE: 'text-status-info-fg', REJECT: 'text-status-danger-fg' } as const;

interface Ctx {
  answers: AnswerState[];
  readOnly: boolean;
  setAnswer: (rfqLineId: string, patch: Partial<AnswerState>) => void;
}
const CounterCtx = React.createContext<Ctx | null>(null);

function AnswerCell({ line }: { line: CounterLine }) {
  const { t } = useTranslation();
  const { answers, readOnly, setAnswer } = React.useContext(CounterCtx)!;
  const answer = answers.find((a) => a.rfqLineId === line.rfqLineId)!;
  const Icon = ANSWER_ICON[answer.answer];
  return (
    <Select value={answer.answer} onValueChange={(value) => setAnswer(line.rfqLineId, { answer: value as CounterAnswer })} disabled={readOnly}>
      <SelectTrigger size='sm' className='h-8 w-40' aria-label={t('supplier.sales.counter.table.answerLabel', { name: line.name })}>
        <span className={cn('flex items-center gap-1.5 font-medium', ANSWER_TONE[answer.answer])}>
          <Icon aria-hidden className='size-3.5' />
          <SelectValue />
        </span>
      </SelectTrigger>
      <SelectContent>
        {(['ACCEPT', 'NEW_PRICE', 'REJECT'] as const).map((value) => (
          <SelectItem key={value} value={value}>
            {t(`supplier.sales.counter.answers.${value}`)}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}

function NewPriceCell({ line }: { line: CounterLine }) {
  const { t } = useTranslation();
  const { answers, readOnly, setAnswer } = React.useContext(CounterCtx)!;
  const answer = answers.find((a) => a.rfqLineId === line.rfqLineId)!;
  if (answer.answer !== 'NEW_PRICE' || readOnly) {
    const price = counterFinalPrice(line, answer);
    return <span className='type-body-strong tabular-nums'>{price ? formatMoney(price) : '—'}</span>;
  }
  const invalid = !counterInRange(line, answer.newPrice);
  return (
    <Input
      inputMode='decimal'
      value={answer.priceText}
      suffix='zł'
      aria-invalid={invalid || undefined}
      aria-label={t('supplier.sales.counter.table.newPriceLabel', { name: line.name })}
      className='ml-auto h-8 w-28 text-right font-semibold tabular-nums'
      onChange={(event) => setAnswer(line.rfqLineId, { priceText: event.target.value, newPrice: parseDecimalInput(event.target.value) ?? undefined })}
    />
  );
}

/** SCR-221 Odpowiedź na kontrpropozycję (PF-02 step 17). 84: SCR-221.01 Wyślij odpowiedź → SCR-220. */
export function CounterResponseScreen({ counterId }: { counterId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useCounterOfferQuery(counterId);
  const bids = useSellerBidsQuery();
  const answer = useAnswerCounterMutation();
  const counter = query.data;
  useCrumbLabel(counter?.rfqTitle);

  const [answers, setAnswers] = React.useState<AnswerState[] | null>(null);
  const [comment, setComment] = React.useState('');
  const [localError, setLocalError] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (!counter || answers) return;
    setAnswers(
      counter.lines.map((line) => {
        const saved = counter.draft?.answers.find((a) => a.rfqLineId === line.rfqLineId);
        const base: CounterLineAnswer = saved ?? { rfqLineId: line.rfqLineId, answer: 'ACCEPT' };
        return { ...base, priceText: base.newPrice ? formatNumber(base.newPrice, { minimumFractionDigits: 2 }) : '' };
      }),
    );
    setComment(counter.draft?.comment ?? '');
  }, [counter, answers]);

  const readOnly = !counter || counter.status !== 'OPEN';
  const setAnswer = React.useCallback((rfqLineId: string, patch: Partial<AnswerState>) => {
    setLocalError(null);
    setAnswers((prev) =>
      prev?.map((a) => {
        if (a.rfqLineId !== rfqLineId) return a;
        const next = { ...a, ...patch };
        return next;
      }) ?? prev,
    );
  }, []);
  const ctx = React.useMemo<Ctx>(() => ({ answers: answers ?? [], readOnly, setAnswer }), [answers, readOnly, setAnswer]);

  const columns = React.useMemo<DataTableColumn<CounterLine>[]>(
    () => [
      {
        id: 'line',
        header: t('supplier.sales.counter.table.line'),
        meta: { label: t('supplier.sales.counter.table.line'), mobile: 'title', cellClassName: 'max-w-48 truncate' },
        cell: ({ row }) => <span title={row.original.name}>{row.original.name}</span>,
      },
      {
        id: 'mine',
        header: t('supplier.sales.counter.table.myPrice'),
        meta: { label: t('supplier.sales.counter.table.myPrice'), width: '110px', type: 'number' },
        cell: ({ row }) => formatMoney(row.original.myPrice),
      },
      {
        id: 'buyer',
        header: t('supplier.sales.counter.table.buyerPrice'),
        meta: { label: t('supplier.sales.counter.table.buyerPrice'), width: '110px', type: 'number' },
        cell: ({ row }) => formatMoney(row.original.buyerPrice),
      },
      {
        id: 'answer',
        header: t('supplier.sales.counter.table.answer'),
        meta: { label: t('supplier.sales.counter.table.answer'), width: '180px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => <AnswerCell line={row.original} />,
      },
      {
        id: 'newPrice',
        header: t('supplier.sales.counter.table.newPrice'),
        meta: { label: t('supplier.sales.counter.table.newPrice'), width: '130px', align: 'right' },
        cell: ({ row }) => <NewPriceCell line={row.original} />,
      },
    ],
    [t],
  );

  if (query.isLoading) return <StateFrame type='loading' loadingPreset='card' loadingCount={3} />;
  if (query.isError) return <StateFrame type='error' onRetry={() => void query.refetch()} />;
  if (!counter) {
    return <StateFrame type='notFound' title={t('supplier.sales.counter.notFound')} onBack={() => navigate({ to: '/supplier/bids' })} />;
  }

  const current = answers ?? [];
  const margin = counterOfferMargin(counter, current);
  const bid = bids.data?.find((b) => b.id === counter.bidId);
  const due = `${formatDayMonth(counter.dueAt)}, ${formatTime(counter.dueAt)}`;
  const range = counter.lines.find((l) => current.find((a) => a.rfqLineId === l.rfqLineId)?.answer === 'NEW_PRICE') ?? counter.lines[0]!;
  const serverCode = apiErrorCode(answer.error);
  const code = counter.status === 'EXPIRED' ? 'COUNTER_EXPIRED' : (localError ?? serverCode);
  const lowestLine = counter.lines
    .map((l) => marginPct(counterFinalPrice(l, current.find((a) => a.rfqLineId === l.rfqLineId)) ?? l.myPrice, l.unitCost))
    .sort((a, b) => a - b)[0];

  const send = () => {
    const outOfRange = counter.lines.some((line) => {
      const a = current.find((x) => x.rfqLineId === line.rfqLineId);
      return a?.answer === 'NEW_PRICE' && !counterInRange(line, a.newPrice);
    });
    if (outOfRange) {
      setLocalError('COUNTER_ANSWER_OUT_OF_RANGE');
      return;
    }
    answer.mutate(
      { counterId: counter.id, answers: current.map(({ rfqLineId, answer: a, newPrice }) => ({ rfqLineId, answer: a, newPrice })), comment },
      {
        onSuccess: () => {
          toast.success(t('supplier.sales.counter.sent'));
          void navigate({ to: '/supplier/bids' });
        },
      },
    );
  };

  return (
    <CounterCtx.Provider value={ctx}>
      <div className='flex min-w-0 flex-col gap-6'>
        <PageHeader
          type='detail'
          eyebrow={<BackLink to='/supplier/bids'>{t('supplier.sales.counter.back')}</BackLink>}
          title={t('supplier.sales.counter.title')}
          meta={t('supplier.sales.counter.meta', { title: counter.rfqTitle, buyer: counter.buyerName })}
          actions={
            <Button onClick={send} disabled={readOnly || answer.isPending}>
              <Send aria-hidden />
              {t('supplier.sales.counter.send')}
            </Button>
          }
        />
        {code ? (
          <Notice
            tone={code === 'COUNTER_EXPIRED' ? 'warning' : 'danger'}
            layout='banner'
            title={t(`supplier.sales.errors.${code}.title`, { defaultValue: t('supplier.sales.common.errorTitle') })}
          >
            {t(`supplier.sales.errors.${code}.text`, {
              defaultValue: t('supplier.sales.errors.generic'),
              margin: `${formatNumber(lowestLine ?? 0, { maximumFractionDigits: 1 })} %`,
              minimum: 5,
            })}
          </Notice>
        ) : null}
        {counter.status === 'ANSWERED' ? (
          <Notice tone='success' title={t('supplier.sales.counter.answeredTitle')}>
            {t('supplier.sales.counter.answeredText')}
          </Notice>
        ) : null}
        {counter.status === 'OPEN' ? <CountdownTimer deadline={counter.dueAt} label={t('supplier.sales.counter.countdown', { due })} /> : null}

        <DetailLayout
          asideLabel={t('supplier.sales.counter.margin.title')}
          aside={
            <>
              <Section title={t('supplier.sales.counter.margin.title')}>
                <div className='flex flex-col gap-4'>
                  <MarginMeter percent={margin.pct} className='max-w-none' label={t('supplier.sales.counter.margin.label')} />
                  <KeyValueList density='flush'
                    items={[
                      ...counter.lines.map((l) => ({
                        key: l.rfqLineId,
                        label: l.name.split(' ').slice(0, 2).join(' '),
                        value: t('supplier.sales.counter.margin.line', {
                          value: `${formatNumber(marginPct(counterFinalPrice(l, current.find((a) => a.rfqLineId === l.rfqLineId)) ?? l.myPrice, l.unitCost), { minimumFractionDigits: 1, maximumFractionDigits: 1 })} %`,
                        }),
                      })),
                      {
                        key: 'policy',
                        label: t('supplier.sales.counter.margin.policy'),
                        value: `${formatNumber(counter.policyMinMarginPct, { minimumFractionDigits: 1, maximumFractionDigits: 1 })} %`,
                        separated: true,
                      },
                      {
                        key: 'value',
                        label: t('supplier.sales.counter.margin.newValue'),
                        // Landed value, as in SCR-220 "Wartość": lines after the answers + platform delivery.
                        value: formatMoney(fromCents(toCents(margin.value) + toCents(bid?.delivery.total ?? '0'))),
                        total: true,
                      },
                    ]}
                  />
                </div>
              </Section>
              {bid?.validUntil ? <InfoNote icon={Lock}>{t('supplier.sales.counter.binding', { date: formatDate(bid.validUntil) })}</InfoNote> : null}
            </>
          }
        >
          <Section title={t('supplier.sales.counter.lines')}>
            <div className='flex flex-col gap-4'>
              <DataTable label={t('supplier.sales.counter.table.label')} columns={columns} data={counter.lines} getRowId={(l) => l.rfqLineId} loading={!answers} />
              <InfoNote icon={Info}>
                {t('supplier.sales.counter.rangeNote', { range: `${formatNumber(range.buyerPrice, { minimumFractionDigits: 2 })}–${formatMoney(range.myPrice)}` })}
              </InfoNote>
            </div>
          </Section>
          <Section title={t('supplier.sales.counter.comment')}>
            <Field label={t('supplier.sales.counter.message')}>
              <CountedTextarea
                maxLength={500}
                value={comment}
                disabled={readOnly}
                placeholder={t('supplier.sales.counter.messagePlaceholder')}
                onChange={(event) => setComment(event.target.value)}
              />
            </Field>
          </Section>
        </DetailLayout>
      </div>
    </CounterCtx.Provider>
  );
}
