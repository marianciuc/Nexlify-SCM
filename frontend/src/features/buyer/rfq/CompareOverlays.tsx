import { Info, MessagesSquare, RefreshCw, RotateCcw, Send } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  bidLineFor,
  DEFAULT_WEIGHTS,
  parseDecimalInput,
  toCents,
  useRfqEvaluationMutation,
  useSendRfqCounterMutation,
  weightsSum,
  weightsValid,
  type BuyerBid,
  type BuyerRfq,
  type ScoreWeights,
} from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { QuoteBreakdown } from '@/components/domain/orders/QuoteBreakdown';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { Field } from '@/components/forms/FormField';
import { SliderField } from '@/components/forms/SliderField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import {
  formatDate,
  formatDateTime,
  formatMoney,
  formatNumber,
  formatPercent,
  formatQuantity,
} from '@/lib/format';


import { briefLineName, rfqErrorCopy } from './shared';

const decimal = (value: number) => value.toFixed(2).replace('.', ',');
const WEIGHT_KEYS = ['price', 'leadTime', 'completeness', 'reliability'] as const;

/** DRW-102 Wagi oceny. 84: .01 Przelicz, .02 Przywróć domyślne. X: sum of weights ≠ 1. */
export function WeightsSheet({ rfq, open, onOpenChange }: { rfq: BuyerRfq; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const evaluate = useRfqEvaluationMutation();
  const [weights, setWeights] = React.useState<ScoreWeights>(rfq.weights);

  React.useEffect(() => {
    if (open) setWeights(rfq.weights);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const sum = weightsSum(weights);
  const valid = weightsValid(weights);
  const diff = Math.round((1 - sum) * 100) / 100;

  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      width={400}
      title={t('buyer.rfq.weights.title')}
      description={t('buyer.rfq.weights.description')}
      footer={
        <>
          <Button variant='ghost' onClick={() => setWeights({ ...DEFAULT_WEIGHTS })}>
            <RotateCcw aria-hidden />
            {t('buyer.rfq.weights.reset')}
          </Button>
          <Button
            disabled={!valid}
            loading={evaluate.isPending}
            onClick={() =>
              evaluate.mutate(
                { rfqId: rfq.id, weights },
                {
                  onSuccess: () => {
                    toast.success(t('buyer.rfq.weights.done'));
                    onOpenChange(false);
                  },
                },
              )
            }
          >
            <RefreshCw aria-hidden />
            {t('buyer.rfq.weights.submit')}
          </Button>
        </>
      }
    >
      <div className='flex flex-col gap-5'>
        {!valid ? (
          <Notice align='center'
            tone='danger'
            className='items-start'
            title={t('buyer.rfq.weights.sumTitle', { sum: decimal(sum) })}
            description={t(diff > 0 ? 'buyer.rfq.weights.sumIncrease' : 'buyer.rfq.weights.sumDecrease', { diff: decimal(Math.abs(diff)) })}
          />
        ) : null}
        {WEIGHT_KEYS.map((key) => (
          <div key={key} className='flex flex-col gap-1'>
            <SliderField
              label={t(`buyer.rfq.weights.${key}`)}
              min={0}
              max={100}
              step={5}
              value={[Math.round(weights[key] * 100)]}
              onValueChange={([value]) => setWeights((w) => ({ ...w, [key]: (value ?? 0) / 100 }))}
              formatValue={(value) => decimal(value / 100)}
            />
            <span className='type-caption text-muted-foreground'>{t('buyer.rfq.weights.default', { value: decimal(DEFAULT_WEIGHTS[key]) })}</span>
          </div>
        ))}
        {rfqErrorCopy(t, evaluate.error) ? <Notice align='center' tone='danger' title={rfqErrorCopy(t, evaluate.error)!.title} description={rfqErrorCopy(t, evaluate.error)!.description} /> : null}
      </div>
    </DetailSheet>
  );
}

type BidLineRow = { id: string; name: string; price: string; quantity: string; substitute: string | null };

/** DRW-103 Oferta sprzedawcy — szczegóły. 84: .01 Kontrpropozycja → DLG-115, .02 Zamknij. */
export function BidDetailSheet({
  rfq,
  bid,
  open,
  onOpenChange,
  onCounter,
}: {
  rfq: BuyerRfq;
  bid: BuyerBid;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onCounter?: () => void;
}) {
  const { t } = useTranslation();
  const rows: BidLineRow[] = rfq.lines.flatMap((line) => {
    const bidLine = bidLineFor(bid, line.id);
    return bidLine
      ? [{ id: line.id, name: briefLineName(line.name) + (line.name.split(/[\s,]+/)[2] ? ` ${line.name.split(/[\s,]+/).slice(2, 4).join(' ')}` : ''), price: formatMoney(bidLine.unitPrice), quantity: formatQuantity(bidLine.quantity, line.unit), substitute: bidLine.substitute?.name ?? null }]
      : [];
  });
  const columns = React.useMemo<DataTableColumn<BidLineRow>[]>(
    () => [
      {
        id: 'line',
        header: t('buyer.rfq.bidSheet.table.line'),
        meta: { label: t('buyer.rfq.bidSheet.table.line'), mobile: 'title' },
        cell: ({ row }) => (
          <span className='flex flex-col'>
            <span>{row.original.name}</span>
            {row.original.substitute ? <span className='type-caption text-status-info-fg'>{t('domain.matrix.substitute', { name: row.original.substitute })}</span> : null}
          </span>
        ),
      },
      { id: 'price', header: t('buyer.rfq.bidSheet.table.price'), meta: { label: t('buyer.rfq.bidSheet.table.price'), width: '110px', type: 'number' }, cell: ({ row }) => row.original.price },
      { id: 'quantity', header: t('buyer.rfq.bidSheet.table.quantity'), meta: { label: t('buyer.rfq.bidSheet.table.quantity'), width: '120px', mobile: 'trailing' }, cell: ({ row }) => row.original.quantity },
    ],
    [t],
  );
  const proposals = bid.lines.filter((l) => l.proposedProduct);
  const substitutes = bid.lines.filter((l) => l.substitute);
  const counterDone = Boolean(rfq.counter);

  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.bidSheet.title', { seller: bid.sellerName })}
      description={[
        t('buyer.rfq.bidSheet.submitted', { date: formatDateTime(bid.submittedAt) }),
        bid.validUntil ? t(bid.expired ? 'buyer.rfq.bidSheet.expired' : 'buyer.rfq.bidSheet.validUntil', { date: formatDate(bid.validUntil) }) : null,
      ]
        .filter(Boolean)
        .join(' · ')}
      footer={
        <>
          <Button variant='ghost' onClick={() => onOpenChange(false)}>
            {t('buyer.rfq.common.close')}
          </Button>
          <Button disabled={!onCounter || bid.expired} onClick={onCounter} title={counterDone ? t('buyer.rfq.errors.COUNTER_ROUND_USED.description') : undefined}>
            <MessagesSquare aria-hidden />
            {t('buyer.rfq.compare.counter')}
          </Button>
        </>
      }
    >
      <div className='flex flex-col gap-4'>
        <KeyValueList
          items={[
            { label: t('buyer.rfq.bidSheet.reliability'), value: t('buyer.rfq.bidSheet.reliabilityValue', { score: bid.reliability }) },
            { label: t('buyer.rfq.bidSheet.onTime'), value: formatPercent(bid.onTimePct / 100, { maximumFractionDigits: 0 }) },
            { label: t('buyer.rfq.bidSheet.claims'), value: formatPercent(bid.claimsPct / 100) },
            { label: t('buyer.rfq.bidSheet.leadTime'), value: t('buyer.rfq.bidSheet.leadTimeValue', { count: bid.leadTimeDays }) },
          ]}
        />
        <DataTable label={t('buyer.rfq.bidSheet.table.label')} columns={columns} data={rows} getRowId={(row) => row.id} density='compact' />
        <QuoteBreakdown
          className='max-w-none'
          mode={bid.delivery.estimated ? 'Fallback' : 'Normal'}
          title={t('buyer.rfq.bidSheet.delivery.title')}
          lines={[
            { label: t('buyer.rfq.bidSheet.delivery.transport', { pallets: t('buyer.rfq.bidSheet.delivery.pallets', { count: bid.delivery.pallets }), km: formatNumber(bid.delivery.distanceKm) }), amount: bid.delivery.transport },
            // a logistic quote is one tariff price (fuel and window included): only the estimate itemises them
            ...(bid.delivery.estimated === false
              ? []
              : [
                  { label: t('buyer.rfq.bidSheet.delivery.fuel', { pct: bid.delivery.fuelSurchargePct }), amount: bid.delivery.fuelSurcharge },
                  { label: t('buyer.rfq.bidSheet.delivery.window', { window: bid.delivery.window }), amount: bid.delivery.windowFee },
                ]),
          ]}
          total={bid.delivery.total}
        />
        {substitutes.map((l) => (
          <InfoNote key={l.rfqLineId} icon={Info}>
            {t('buyer.rfq.bidSheet.substituteNote', { line: briefLineName(rfq.lines.find((x) => x.id === l.rfqLineId)?.name ?? ''), name: l.substitute!.name, reason: l.substitute!.reason })}
          </InfoNote>
        ))}
        {proposals.map((l) => (
          <InfoNote key={l.rfqLineId} icon={Info}>
            {t('buyer.rfq.bidSheet.proposalNote', { line: briefLineName(rfq.lines.find((x) => x.id === l.rfqLineId)?.name ?? '').split(' ')[0], name: l.proposedProduct!.name })}
          </InfoNote>
        ))}
      </div>
    </DetailSheet>
  );
}

const HOURS = [24, 48, 72] as const;

/** DLG-115 Kontrpropozycja (one round). 84: .01 Wyślij kontrpropozycję → toast, .02 Anuluj. X: 409 COUNTER_ROUND_USED. */
export function CounterDialog({ rfq, bid, open, onOpenChange }: { rfq: BuyerRfq; bid: BuyerBid | null; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const send = useSendRfqCounterMutation();
  const [prices, setPrices] = React.useState<Record<string, string>>({});
  const [comment, setComment] = React.useState('');
  const [hours, setHours] = React.useState<number>(48);
  const [touched, setTouched] = React.useState(false);

  const lines = React.useMemo(
    () =>
      bid
        ? rfq.lines.flatMap((line) => {
            const bidLine = bidLineFor(bid, line.id);
            return bidLine ? [{ line, bidLine }] : [];
          })
        : [],
    [rfq.lines, bid],
  );

  React.useEffect(() => {
    if (!open) return;
    // Suggest the target price where the offer is above it; other lines stay out of the counter-offer.
    setPrices(
      Object.fromEntries(
        lines.map(({ line, bidLine }) => [line.id, line.targetPrice && toCents(line.targetPrice) < toCents(bidLine.unitPrice) ? line.targetPrice.replace('.', ',') : '']),
      ),
    );
    setComment('');
    setHours(48);
    setTouched(false);
    send.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, bid?.sellerId]);

  const parsed = lines.map(({ line, bidLine }) => {
    const raw = (prices[line.id] ?? '').trim();
    const price = raw ? parseDecimalInput(raw) : null;
    const invalid = Boolean(raw) && (!price || toCents(price) <= 0 || toCents(price) >= toCents(bidLine.unitPrice));
    return { line, bidLine, raw, price, invalid };
  });
  const chosen = parsed.filter((p) => p.price && !p.invalid);
  const due = new Date(Date.now() + hours * 3_600_000);
  const roundUsed = Boolean(rfq.counter);
  const hasError = Boolean(send.error) || roundUsed;
  type CounterRow = (typeof parsed)[number];
  const columns: DataTableColumn<CounterRow>[] = [
    {
      id: 'line',
      header: t('buyer.rfq.counterDialog.table.line'),
      meta: { label: t('buyer.rfq.counterDialog.table.line'), mobile: 'title' },
      cell: ({ row }) => <span className='block max-w-[220px] truncate'>{row.original.line.name}</span>,
    },
    {
      id: 'offer',
      header: t('buyer.rfq.counterDialog.table.offer'),
      meta: { label: t('buyer.rfq.counterDialog.table.offer'), width: '100px', type: 'number' },
      cell: ({ row }) => formatMoney(row.original.bidLine.unitPrice),
    },
    {
      id: 'yours',
      header: t('buyer.rfq.counterDialog.table.yours'),
      meta: { label: t('buyer.rfq.counterDialog.table.yours'), width: '150px', align: 'right', mobile: 'trailing' },
      cell: ({ row }) => (
        <Input
          inputMode='decimal'
          value={row.original.raw}
          disabled={roundUsed}
          placeholder='—'
          aria-label={t('buyer.rfq.counterDialog.priceFor', { name: row.original.line.name })}
          aria-invalid={row.original.invalid || undefined}
          onChange={(e) => setPrices((p) => ({ ...p, [row.original.line.id]: e.target.value }))}
          suffix='zł'
          className='text-right font-medium tabular-nums'
        />
      ),
    },
  ];

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.counterDialog.title', { seller: bid?.sellerName ?? '' })}
      description={t('buyer.rfq.counterDialog.description', { hours })}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('buyer.rfq.counterDialog.submit')}
        </>
      }
      submitting={send.isPending}
      submitDisabled={!bid || roundUsed}
      error={
        send.error
          ? rfqErrorCopy(t, send.error)
          : roundUsed
            ? { title: t('buyer.rfq.errors.withCode', { title: t('buyer.rfq.errors.COUNTER_ROUND_USED.title'), status: 409, code: 'COUNTER_ROUND_USED' }), description: t('buyer.rfq.errors.COUNTER_ROUND_USED.description') }
            : touched && !chosen.length
              ? { title: t('buyer.rfq.errors.COUNTER_EMPTY.title'), description: t('buyer.rfq.errors.COUNTER_EMPTY.description') }
              : null
      }
      onSubmit={() => {
        setTouched(true);
        if (!bid || parsed.some((p) => p.invalid) || !chosen.length) return;
        send.mutate(
          { rfqId: rfq.id, sellerId: bid.sellerId, lines: chosen.map((p) => ({ rfqLineId: p.line.id, price: p.price! })), comment: comment.trim(), hours },
          {
            onSuccess: () => {
              toast.success(t('buyer.rfq.counterDialog.done'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <DataTable label={t('buyer.rfq.counterDialog.table.label')} columns={columns} data={parsed} getRowId={(row) => row.line.id} density='compact' />
      {parsed.some((p) => p.invalid) ? <p className='type-caption text-destructive'>{t('buyer.rfq.errors.COUNTER_PRICE_INVALID.description')}</p> : null}
      <Field label={t('buyer.rfq.counterDialog.comment')}>
        <CountedTextarea maxLength={500} value={comment} disabled={roundUsed} placeholder={t('buyer.rfq.counterDialog.commentPlaceholder')} onChange={(e) => setComment(e.target.value)} />
      </Field>
      <Field label={t('buyer.rfq.counterDialog.due')}>
        <Select value={String(hours)} onValueChange={(v) => setHours(Number(v))} disabled={roundUsed}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {HOURS.map((h) => (
              <SelectItem key={h} value={String(h)}>
                {t('buyer.rfq.counterDialog.dueOption', { hours: h, date: formatDateTime(h === hours ? due : new Date(Date.now() + h * 3_600_000)).replace(/\.\d{4}/, '') })}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      {!hasError ? <Notice align='center' tone='warning' className='items-start' title={t('buyer.rfq.counterDialog.oneRoundTitle')} description={t('buyer.rfq.counterDialog.oneRoundText')} /> : null}
    </FormDialog>
  );
}
