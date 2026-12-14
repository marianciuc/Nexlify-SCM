import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeftRight, Ban, CircleAlert, RotateCcw, Save, Send, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerOffersQuery, useSellerWarehousesQuery, type SellerOffer } from '@/api/catalog';
import { bidLinesValue, bidQuantityIssue, deliveryQuoteFor, fromCents, parseDecimalInput, toCents, useSaveBidMutation, useSellerBidsQuery, useSellerRfqQuery, type BidLinePayload, type BidQuantityIssue, type BidSubstitute, type SellerBid, type SellerRfq } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell } from '@/components/data/DataTableCells';
import { QuoteBreakdown } from '@/components/domain/orders/QuoteBreakdown';
import { Notice } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { apiErrorCode } from '@/lib/api-error-copy';
import { formatDayMonth, formatMoney, formatNumber, formatTime, formatWeekdayDate } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';


import { SubstituteDialog, type SubstituteTarget } from './SubstituteDialog';

interface FormLine extends BidLinePayload {
  name: string;
  requested: number;
  /** Raw input text so typing "2,5" is not reformatted mid-edit. */
  priceText: string;
}

interface FormCtx {
  lines: FormLine[];
  offers: SellerOffer[];
  readOnly: boolean;
  /** I5 per line (index-aligned with `lines`), null = the quantity is fine. */
  issues: (BidQuantityIssue | null)[];
  update: (index: number, patch: Partial<FormLine>) => void;
  openSubstitute: (index: number) => void;
}

/** I5 for one form line, checked against the effective offer (the substitute's when there is one). */
function lineQuantityIssue(line: FormLine, offers: SellerOffer[], partialAllowed: boolean): BidQuantityIssue | null {
  if (line.skipped) return null;
  const offer = offers.find((o) => o.id === (line.substitute?.offerId ?? line.offerId));
  return bidQuantityIssue(line.quantity, line.requested, partialAllowed, offer);
}

const priceInput = (value: string) => formatNumber(value, { minimumFractionDigits: 2, maximumFractionDigits: 2 });

const BidFormContext = React.createContext<FormCtx | null>(null);
const useForm = () => React.useContext(BidFormContext)!;

function initialLines(rfq: SellerRfq, bid: SellerBid | undefined, offers: SellerOffer[]): FormLine[] {
  return rfq.lines.map((rfqLine) => {
    const existing = bid?.lines.find((l) => l.rfqLineId === rfqLine.id);
    const offer = offers.find((o) => o.id === (existing?.offerId ?? rfqLine.matchedOfferId));
    const unitPrice = existing?.unitPrice ?? offer?.netPrice ?? '0.00';
    return {
      rfqLineId: rfqLine.id,
      name: offer?.productName ?? rfqLine.name,
      requested: rfqLine.quantity,
      offerId: existing ? existing.offerId : (rfqLine.matchedOfferId ?? null),
      unitPrice,
      priceText: priceInput(existing?.substitute?.unitPrice ?? unitPrice),
      quantity: existing && !existing.skipped ? existing.quantity : rfqLine.quantity,
      leadTimeDays: existing?.leadTimeDays || 3,
      skipped: existing?.skipped ?? false,
      substitute: existing?.substitute ?? null,
    };
  });
}

function LineCell({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines } = useForm();
  const line = lines[index]!;
  return (
    <div className='flex min-w-0 flex-col gap-1'>
      <span className={line.skipped ? 'type-body text-muted-foreground line-through' : 'type-body text-foreground'}>{line.name}</span>
      {line.substitute ? (
        <StatusChip tone='info' icon={ArrowLeftRight} label={t('supplier.sales.bidForm.table.substituteBadge', { sku: line.substitute.sku })} />
      ) : null}
    </div>
  );
}

function OfferCell({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines, offers, readOnly, update } = useForm();
  const line = lines[index]!;
  const label = (o: SellerOffer) =>
    `${t('supplier.sales.bidForm.table.offerOption', { sku: o.sku, stock: formatNumber(o.available) })}${
      o.status !== 'ACTIVE' ? ` · ${t('supplier.sales.bidForm.table.paused')}` : ''
    }`;
  if (readOnly || line.skipped) {
    const offer = offers.find((o) => o.id === line.offerId);
    return <span className='type-body text-muted-foreground'>{offer ? label(offer) : t('supplier.sales.bidForm.table.noOffer')}</span>;
  }
  return (
    <Select
      value={line.offerId ?? ''}
      onValueChange={(offerId) => {
        const offer = offers.find((o) => o.id === offerId);
        update(index, {
          offerId,
          name: offer?.productName ?? line.name,
          unitPrice: offer?.netPrice ?? line.unitPrice,
          priceText: offer ? priceInput(offer.netPrice) : line.priceText,
        });
      }}
    >
      <SelectTrigger size='sm' className='h-8 w-full min-w-44' aria-label={t('supplier.sales.bidForm.table.offerLabel', { name: line.name })}>
        <SelectValue placeholder={t('supplier.sales.bidForm.table.chooseOffer')} />
      </SelectTrigger>
      <SelectContent>
        {offers
          .filter((o) => o.status !== 'ARCHIVED')
          .map((o) => (
            <SelectItem key={o.id} value={o.id}>
              {label(o)}
            </SelectItem>
          ))}
      </SelectContent>
    </Select>
  );
}

function PriceCell({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines, readOnly, update } = useForm();
  const line = lines[index]!;
  const price = line.substitute?.unitPrice ?? line.unitPrice;
  if (readOnly || line.skipped) return <span className='type-body-strong tabular-nums'>{line.skipped ? '—' : formatMoney(price)}</span>;
  return (
    <Input
      inputMode='decimal'
      value={line.priceText}
      suffix='zł'
      aria-label={t('supplier.sales.bidForm.table.priceLabel', { name: line.name })}
      className='h-8 w-28 text-right font-semibold tabular-nums'
      onChange={(event) => {
        const text = event.target.value;
        const parsed = parseDecimalInput(text);
        if (line.substitute) update(index, { priceText: text, substitute: { ...line.substitute, unitPrice: parsed ?? '0.00' } });
        else update(index, { priceText: text, unitPrice: parsed ?? '0.00' });
      }}
    />
  );
}

function quantityIssueText(t: ReturnType<typeof useTranslation>['t'], issue: BidQuantityIssue): string {
  const qty = (n: number) => formatNumber(n);
  switch (issue.code) {
    case 'BID_OFFER_INVALID':
      return t(`supplier.sales.bidForm.qtyRule.${issue.kind}`, { qty: qty(issue.limit) });
    case 'PARTIAL_QTY_NOT_ALLOWED':
      return t('supplier.sales.bidForm.qtyRule.partial', { qty: qty(issue.limit) });
    case 'OFFER_QTY_RULE':
      return t(`supplier.sales.bidForm.qtyRule.${issue.kind}`, { moq: qty(issue.moq), step: qty(issue.multiple) });
  }
}

function QuantityCell({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines, issues, readOnly, update } = useForm();
  const line = lines[index]!;
  const issue = issues[index] ?? null;
  const errorId = `bid-qty-error-${line.rfqLineId}`;
  if (readOnly || line.skipped) {
    return <span className='type-body tabular-nums'>{line.skipped ? t('supplier.sales.bidForm.table.skipped') : `${formatNumber(line.quantity)} szt.`}</span>;
  }
  return (
    <div className='flex min-w-0 flex-col gap-1'>
      <Input
        inputMode='numeric'
        value={String(line.quantity)}
        suffix='szt.'
        aria-label={t('supplier.sales.bidForm.table.quantityLabel', { name: line.name })}
        aria-invalid={issue ? true : undefined}
        aria-describedby={issue ? errorId : undefined}
        className='h-8 w-28 tabular-nums'
        onChange={(event) => update(index, { quantity: Number(event.target.value.replace(/\D/g, '')) || 0 })}
      />
      {issue ? (
        <p id={errorId} role='alert' className='flex items-start gap-1 type-caption-strong text-destructive'>
          <CircleAlert aria-hidden='true' className='mt-0.5 size-3.5 shrink-0' />
          {quantityIssueText(t, issue)}
        </p>
      ) : null}
    </div>
  );
}

function LeadCell({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines, readOnly, update } = useForm();
  const line = lines[index]!;
  if (readOnly || line.skipped) return <span className='type-body'>{line.skipped ? '—' : t('supplier.sales.common.days', { count: line.leadTimeDays })}</span>;
  return (
    <Input
      inputMode='numeric'
      value={String(line.leadTimeDays)}
      suffix={t('supplier.sales.common.daysUnit')}
      aria-label={t('supplier.sales.bidForm.table.leadLabel', { name: line.name })}
      className='h-8 w-24 tabular-nums'
      onChange={(event) => update(index, { leadTimeDays: Number(event.target.value.replace(/\D/g, '')) || 0 })}
    />
  );
}

function RowActions({ index }: { index: number }) {
  const { t } = useTranslation();
  const { lines, readOnly, update, openSubstitute } = useForm();
  const line = lines[index]!;
  if (readOnly) return null;
  return (
    <ActionsCell
      label={t('supplier.sales.common.more')}
      actions={[
        line.substitute
          ? { label: t('supplier.sales.bidForm.rowActions.removeSubstitute'), icon: Trash2, onSelect: () => update(index, { substitute: null, priceText: priceInput(line.unitPrice) }) }
          : { label: t('supplier.sales.bidForm.rowActions.substitute'), icon: ArrowLeftRight, onSelect: () => openSubstitute(index), disabled: line.skipped },
        line.skipped
          ? { label: t('supplier.sales.bidForm.rowActions.restore'), icon: RotateCcw, onSelect: () => update(index, { skipped: false }) }
          : { label: t('supplier.sales.bidForm.rowActions.skip'), icon: Ban, onSelect: () => update(index, { skipped: true }), separated: true },
      ]}
    />
  );
}

/** SCR-219 Formularz oferty (PF-02 step 11). 84: .01 Zaproponuj zamiennik → DLG-212, .02 Wyślij → SCR-220, .03 Zapisz szkic. */
export function BidFormScreen({ rfqId }: { rfqId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const rfqQuery = useSellerRfqQuery(rfqId);
  const offersQuery = useSellerOffersQuery();
  const bidsQuery = useSellerBidsQuery();
  const warehouses = useSellerWarehousesQuery();
  const save = useSaveBidMutation();
  const substituteDialog = useUrlDialog('DLG-212');

  const rfq = rfqQuery.data;
  useCrumbLabel(rfq?.number);
  const offers = React.useMemo(() => offersQuery.data ?? [], [offersQuery.data]);
  const bid = bidsQuery.data?.find((b) => b.rfqId === rfqId && b.status !== 'WITHDRAWN');
  const ready = Boolean(rfq && offersQuery.data && bidsQuery.data);

  const [lines, setLines] = React.useState<FormLine[] | null>(null);
  const [validUntil, setValidUntil] = React.useState<Date | undefined>();
  const [warehouseId, setWarehouseId] = React.useState('');
  const [notes, setNotes] = React.useState('');
  const [substituteIndex, setSubstituteIndex] = React.useState(0);
  const [touched, setTouched] = React.useState(false);

  // Initialise once all data is in (existing bid or auto-matched offers).
  React.useEffect(() => {
    if (!ready || lines) return;
    setLines(initialLines(rfq!, bid, offers));
    setValidUntil(bid?.validUntil ? new Date(bid.validUntil) : new Date(new Date(rfq!.deadline).getTime() + 7 * 86_400_000));
    setWarehouseId(bid?.warehouseId ?? '');
    setNotes(bid?.notes ?? '');
  }, [ready, lines, rfq, bid, offers]);

  React.useEffect(() => {
    if (!warehouseId && warehouses.data?.[0]) setWarehouseId(warehouses.data[0].id);
  }, [warehouseId, warehouses.data]);

  const closed = rfq ? rfq.status !== 'PUBLISHED' || new Date(rfq.deadline).getTime() <= Date.now() : false;
  const negotiating = bid?.status === 'COUNTERED';
  const readOnly = closed || negotiating;

  const update = React.useCallback((index: number, patch: Partial<FormLine>) => {
    setLines((prev) => prev?.map((line, i) => (i === index ? { ...line, ...patch } : line)) ?? prev);
  }, []);
  const openSubstitute = React.useCallback(
    (index: number) => {
      setSubstituteIndex(index);
      substituteDialog.openDialog();
    },
    [substituteDialog],
  );

  const partialAllowed = rfq?.partialQuantities ?? true;
  const issues = React.useMemo(() => (lines ?? []).map((line) => lineQuantityIssue(line, offers, partialAllowed)), [lines, offers, partialAllowed]);
  const ctx = React.useMemo<FormCtx>(
    () => ({ lines: lines ?? [], offers, readOnly, issues, update, openSubstitute }),
    [lines, offers, readOnly, issues, update, openSubstitute],
  );

  const columns = React.useMemo<DataTableColumn<FormLine>[]>(
    () => [
      { id: 'line', header: t('supplier.sales.bidForm.table.line'), meta: { label: t('supplier.sales.bidForm.table.line'), mobile: 'title' }, cell: ({ row }) => <LineCell index={row.index} /> },
      { id: 'offer', header: t('supplier.sales.bidForm.table.offer'), meta: { label: t('supplier.sales.bidForm.table.offer'), width: '210px' }, cell: ({ row }) => <OfferCell index={row.index} /> },
      { id: 'price', header: t('supplier.sales.bidForm.table.price'), meta: { label: t('supplier.sales.bidForm.table.price'), width: '130px', align: 'right' }, cell: ({ row }) => <PriceCell index={row.index} /> },
      { id: 'quantity', header: t('supplier.sales.bidForm.table.quantity'), meta: { label: t('supplier.sales.bidForm.table.quantity'), width: '130px' }, cell: ({ row }) => <QuantityCell index={row.index} /> },
      { id: 'lead', header: t('supplier.sales.bidForm.table.lead'), meta: { label: t('supplier.sales.bidForm.table.lead'), width: '110px' }, cell: ({ row }) => <LeadCell index={row.index} /> },
      { id: 'actions', header: '', meta: { type: 'actions', width: '56px', mobile: 'hidden' }, cell: ({ row }) => <RowActions index={row.index} /> },
    ],
    [t],
  );

  if (rfqQuery.isLoading || offersQuery.isLoading || bidsQuery.isLoading) return <StateFrame type='loading' loadingPreset='card' loadingCount={3} />;
  if (rfqQuery.isError || offersQuery.isError || bidsQuery.isError) {
    return <StateFrame type='error' onRetry={() => void Promise.all([rfqQuery.refetch(), offersQuery.refetch(), bidsQuery.refetch()])} />;
  }
  if (!rfq) {
    return (
      <StateFrame
        type='notFound'
        title={t('supplier.sales.common.notFound')}
        description={t('supplier.sales.common.notFoundText')}
        onBack={() => navigate({ to: '/supplier/bids/board' })}
      />
    );
  }

  const formLines = lines ?? [];
  const delivery = bid?.delivery ?? deliveryQuoteFor(rfq.id);
  const linesValue = bidLinesValue(formLines);
  const landed = fromCents(toCents(linesValue) + toCents(delivery?.total ?? '0'));
  const deadlineText = `${formatWeekdayDate(rfq.deadline)}, ${formatTime(rfq.deadline)}`;
  const errorCode = apiErrorCode(save.error) ?? (closed ? 'RFQ_NOT_OPEN' : null);
  const target = formLines[substituteIndex];
  const substituteTarget: SubstituteTarget | null = target
    ? { lineName: rfq.lines[substituteIndex]?.name ?? target.name, quantity: target.quantity, offer: offers.find((o) => o.id === target.offerId) ?? null, unitPrice: target.unitPrice }
    : null;

  const submit = (send: boolean) => {
    setTouched(true);
    if (send && !validUntil) return;
    // I5: the backend would answer 422 — the inline errors on the quantity cells already say why
    if (send && issues.some(Boolean)) return;
    save.mutate(
      {
        rfqId: rfq.id,
        lines: formLines.map(({ rfqLineId, offerId, unitPrice, quantity, leadTimeDays, skipped, substitute }) => ({
          rfqLineId,
          offerId,
          unitPrice,
          quantity,
          leadTimeDays,
          skipped,
          substitute,
        })),
        validUntil: validUntil?.toISOString() ?? null,
        warehouseId,
        notes,
        submit: send,
      },
      {
        onSuccess: () => {
          if (send) {
            toast.success(t('supplier.sales.bidForm.sent'));
            void navigate({ to: '/supplier/bids' });
          } else {
            toast.success(t('supplier.sales.bidForm.draftSaved'));
          }
        },
      },
    );
  };

  const addSubstitute = (substitute: BidSubstitute) => {
    update(substituteIndex, {
      substitute,
      priceText: priceInput(substitute.unitPrice),
    });
    substituteDialog.closeDialog();
    toast.success(t('supplier.sales.substitute.added'));
  };

  return (
    <BidFormContext.Provider value={ctx}>
      <div className='flex min-w-0 flex-col gap-6'>
        <PageHeader
          type='detail'
          eyebrow={
            <BackLink to='/supplier/bids/board/$rfqId' params={{ rfqId: rfq.id }}>{rfq.number}</BackLink>
          }
          title={t('supplier.sales.bidForm.title')}
          status={bid ? <StatusChip machine='bid' status={bid.status} size='md' /> : undefined}
          meta={t('supplier.sales.bidForm.meta', { title: rfq.title, buyer: rfq.buyerName, deadline: deadlineText })}
          actions={
            <>
              <Button variant='outline' disabled={readOnly || save.isPending} onClick={() => submit(false)}>
                <Save aria-hidden />
                {t('supplier.sales.bidForm.saveDraft')}
              </Button>
              <Button disabled={readOnly || save.isPending} onClick={() => submit(true)}>
                <Send aria-hidden />
                {t('supplier.sales.bidForm.send')}
              </Button>
            </>
          }
        />

        {errorCode ? (
          <Notice tone='danger' layout='banner' title={t(`supplier.sales.errors.${errorCode}.title`, { defaultValue: t('supplier.sales.common.errorTitle') })}>
            {t(`supplier.sales.errors.${errorCode}.text`, { defaultValue: t('supplier.sales.errors.generic') })}
          </Notice>
        ) : null}
        {negotiating && bid?.counterId ? (
          <Notice
            tone='warning'
            title={t('supplier.sales.bidForm.lockedTitle')}
            action={
              <Link to='/supplier/bids/counter/$counterId' params={{ counterId: bid.counterId }} className={buttonVariants({ variant: 'outline', size: 'sm' })}>
                {t('supplier.sales.bidForm.lockedAction')}
              </Link>
            }
          >
            {t('supplier.sales.bidForm.lockedText')}
          </Notice>
        ) : !readOnly ? (
          <Notice tone='info' title={t('supplier.sales.bidForm.infoTitle')}>
            {t('supplier.sales.bidForm.infoText', { deadline: `${formatDayMonth(rfq.deadline)}, ${formatTime(rfq.deadline)}` })}
          </Notice>
        ) : null}

        <Section
          title={t('supplier.sales.bidForm.lines')}
          actions={
            rfq.substitutesAllowed && !readOnly ? (
              <Button variant='outline' onClick={() => openSubstitute(Math.max(0, formLines.findIndex((l) => !l.skipped && !l.substitute)))}>
                <ArrowLeftRight aria-hidden />
                {t('supplier.sales.bidForm.substitute')}
              </Button>
            ) : undefined
          }
        >
          <DataTable label={t('supplier.sales.bidForm.table.label')} columns={columns} data={formLines} getRowId={(l) => l.rfqLineId} loading={!lines} />
        </Section>

        <DetailLayout
          asideLabel={t('supplier.sales.bidForm.totals.label')}
          aside={
            <>
              {delivery ? (
                <QuoteBreakdown
                  className='max-w-none'
                  mode={delivery.estimated ? 'Fallback' : 'Normal'}
                  title={t('supplier.sales.bidForm.quote.title')}
                  lines={[
                    { label: t('supplier.sales.bidForm.quote.transport', { pallets: delivery.pallets, km: delivery.distanceKm }), amount: delivery.transport },
                    // a logistic quote is one tariff price (fuel and window included): only the estimate itemises them
                    ...(delivery.estimated === false
                      ? []
                      : [
                          { label: t('supplier.sales.bidForm.quote.fuel', { pct: delivery.fuelSurchargePct }), amount: delivery.fuelSurcharge },
                          { label: t('supplier.sales.bidForm.quote.window', { window: delivery.window }), amount: delivery.windowFee },
                        ]),
                  ]}
                  total={delivery.total}
                />
              ) : null}
              <Section aria-label={t('supplier.sales.bidForm.totals.label')}>
                <KeyValueList density='flush'
                  items={[
                    { label: t('supplier.sales.bidForm.totals.lines'), value: formatMoney(linesValue) },
                    { label: t('supplier.sales.bidForm.totals.delivery'), value: formatMoney(delivery?.total ?? '0') },
                    { label: t('supplier.sales.bidForm.totals.landed'), value: formatMoney(landed), separated: true, total: true },
                  ]}
                />
              </Section>
            </>
          }
        >
          <Section title={t('supplier.sales.bidForm.validity.title')}>
            <div className='grid gap-4 sm:grid-cols-2'>
              <Field
                label={t('supplier.sales.bidForm.validity.validUntil')}
                required
                error={touched && !validUntil ? t('supplier.sales.bidForm.validity.validRequired') : undefined}
              >
                <DatePicker mode='single' value={validUntil} onChange={setValidUntil} disabled={readOnly} disabledDays={{ before: new Date() }} />
              </Field>
              <Field label={t('supplier.sales.bidForm.validity.warehouse')}>
                <Select value={warehouseId} onValueChange={setWarehouseId} disabled={readOnly}>
                  <SelectTrigger className='w-full'>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {(warehouses.data ?? []).map((w) => (
                      <SelectItem key={w.id} value={w.id}>
                        {w.code} · {w.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </Field>
            </div>
            <Field label={t('supplier.sales.bidForm.validity.notes')} className='mt-4'>
              <CountedTextarea
                maxLength={500}
                value={notes}
                disabled={readOnly}
                placeholder={t('supplier.sales.bidForm.validity.notesPlaceholder')}
                onChange={(event) => setNotes(event.target.value)}
              />
            </Field>
          </Section>
        </DetailLayout>
      </div>
      <SubstituteDialog
        open={substituteDialog.open}
        onOpenChange={substituteDialog.onOpenChange}
        target={substituteTarget}
        offers={offers}
        onAdd={addSubstitute}
      />
    </BidFormContext.Provider>
  );
}
