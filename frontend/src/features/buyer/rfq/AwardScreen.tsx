import { Link, useNavigate } from '@tanstack/react-router';
import { Check, Clock, Gavel, Info, Plus, RefreshCw, Store } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useDeliveryLocationsQuery } from '@/api/orders/purchase-queries';
import type { DeliveryLocation } from '@/api/orders/purchase-types';
import {
  addSplitEntry,
  awardedByLine,
  awardEntryIssue,
  awardPlanIssues,
  bestWhole,
  bidLineFor,
  coveredLines,
  effectivePlan,
  fromCents,
  planSummary,
  removeSplitEntry,
  splitCandidates,
  toCents,
  useAcceptRfqRequoteMutation,
  useAwardRfqMutation,
  useBuyerRfqQuery,
  useRfqRequoteMutation,
  type AwardIssue,
  type AwardPlanLine,
  type BuyerAwardMode,
  type BuyerRfq,
  type DeliveryRequoteRow,
  type PlanOrder,
  type PlanSummary,
} from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { AwardAllocationRow } from '@/components/domain/rfq/AwardAllocationRow';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import type { ComboboxOption } from '@/components/forms/Combobox';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu';
import { formatDateTime, formatMoney, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';
import { StateFrame } from '@/patterns/StateFrame';

import { Amount, TotalsList } from '../shared/TotalsList';

import { canCompare, rfqErrorCopy, rfqPageState } from './shared';

const cityOf = (location: DeliveryLocation | undefined) => (location?.city ?? '').replace(/^\d{2}-\d{3}\s*/, '');
/** The buyer's default delivery location (first of `/companies/me/locations`); '' while loading. */
const locationLabel = (location: DeliveryLocation | undefined) =>
  location ? `${location.address.replace(/^ul\.\s*/, '')}, ${cityOf(location)}` : '';
const signed = (cents: number) => `${cents > 0 ? '+' : cents < 0 ? '−' : ''}${formatMoney(fromCents(Math.abs(cents)))}`;

/**
 * SCR-120 Przydział zapytania (PF-02 steps 20–22). 84: .01 map the descriptive line, .02 → DLG-116,
 * .03 → DLG-117, .04 → SCR-119. X: 422 FREE_TEXT_UNMAPPED / SELLER_BLOCKED / SPLIT_NOT_ALLOWED, 409 BID_EXPIRED.
 * With `allowSplitAward` a line can be split by quantity between sellers (flow 43 §3, note 23 §4.3 step 4): add or
 * remove a seller's bid per line, live Σ vs the requested quantity, I11 errors inline (422 AWARD_QTY_EXCEEDED,
 * OFFER_QTY_RULE below the offer MOQ) — the same checks the backend runs at `POST /award`.
 */
export function AwardScreen({ requestId }: { requestId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerRfqQuery(requestId);
  const deliveryLocation = useDeliveryLocationsQuery().data?.[0];
  const award = useAwardRfqMutation();
  const confirmDialog = useUrlDialog('DLG-117');
  const requoteDialog = useUrlDialog('DLG-116');
  const rfq = query.data ?? null;
  const state = rfqPageState(query, t, () => navigate({ to: '/buyer/requests' }));
  const [plan, setPlan] = React.useState<AwardPlanLine[] | null>(null);
  const [attempted, setAttempted] = React.useState(false);

  // The plan starts from the comparison (saved plan or the best one) and is edited locally until the award.
  const basePlan = React.useMemo(() => (rfq ? effectivePlan(rfq) : []), [rfq]);
  const current = plan ?? basePlan;

  if (!rfq) {
    return (
      <DetailPage header={{ eyebrow: <BackLink to='/buyer/requests'>{t('buyer.rfq.list.title')}</BackLink>, title: t('buyer.rfq.award.title') }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const param = { requestId: rfq.number };
  const reAward = rfq.status === 'AWARDED' && Boolean(rfq.award?.failedLineIds.length);
  const early = rfq.status === 'PUBLISHED' && rfq.earlyAward && coveredLines(rfq) === rfq.lines.length;
  const allowed = canCompare(rfq) || early || reAward;
  const mode: BuyerAwardMode = new Set(current.map((p) => p.sellerId)).size > 1 ? 'PerItem' : rfq.awardPerLine ? rfq.mode : 'Total';
  const summary = planSummary(rfq, current, rfq.deliveryRequote?.prices ?? {});
  const whole = bestWhole(rfq.lines, rfq.bids);
  const savings = whole && !reAward ? toCents(whole.total) - toCents(summary.net) : null;
  const unmapped = current.filter((p) => rfq.lines.find((l) => l.id === p.rfqLineId)?.source === 'DESCRIPTIVE' && !p.mappedProductId);
  const awardError = rfqErrorCopy(t, award.error);
  // Lines open for this award (a re-award only tops up the failed ones) and the I11 state of the plan.
  const scopeLines = reAward ? rfq.lines.filter((l) => rfq.award!.failedLineIds.includes(l.id)) : rfq.lines;
  const splitAllowed = rfq.awardPerLine;
  const issues = awardPlanIssues({ lines: scopeLines, bids: rfq.bids }, current);
  const sums = awardedByLine(current);
  const shownLines = scopeLines.filter((l) => current.some((p) => p.rfqLineId === l.id) || (splitAllowed && splitCandidates(rfq, current, l.id).length > 0));
  const qty = (value: number, unit: string) => formatQuantity(value, unit);
  const unitOf = (lineId: string) => rfq.lines.find((l) => l.id === lineId)?.unit ?? 'szt.';
  const issueText = (issue: AwardIssue) =>
    t(`buyer.rfq.award.split.issue.${issue.code}`, { name: rfq.lines.find((l) => l.id === issue.rfqLineId)?.name ?? '', qty: qty(issue.limit, unitOf(issue.rfqLineId)) });
  const firstIssue = issues[0];
  // A split by quantity (flow 43 §3) has several entries per line: an entry is (line, seller).
  const update = (lineId: string, sellerId: string, patch: Partial<AwardPlanLine>) =>
    setPlan(current.map((p) => (p.rfqLineId === lineId && p.sellerId === sellerId ? { ...p, ...patch } : p)));

  const productOptions = (lineId: string, sellerId: string): ComboboxOption[] => {
    const proposals = rfq.bids
      .flatMap((bid) => {
        const proposed = bidLineFor(bid, lineId)?.proposedProduct;
        return proposed ? [{ value: proposed.id, label: proposed.name, description: bid.sellerName, own: bid.sellerId === sellerId }] : [];
      })
      .sort((a, b) => Number(b.own) - Number(a.own));
    return proposals.map(({ own: _own, ...option }) => option);
  };

  const submit = () => {
    setAttempted(true);
    award.reset();
    if (unmapped.length || issues.length) return;
    confirmDialog.openDialog();
  };

  const firstUnmapped = unmapped[0] ? rfq.lines.find((l) => l.id === unmapped[0]!.rfqLineId) : undefined;
  const suggestion = firstUnmapped ? productOptions(firstUnmapped.id, unmapped[0]!.sellerId)[0] : undefined;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: (
            <BackLink to='/buyer/requests/$requestId/compare' params={param}>{t('buyer.rfq.compare.title')}</BackLink>
          ),
          title: t('buyer.rfq.award.title'),
          subtitle: [rfq.title, rfq.number, t(`buyer.rfq.award.mode.${mode}`)].join(' · '),
          actions: allowed ? (
            <>
              <Button variant='outline' disabled={!current.length} onClick={requoteDialog.openDialog}>
                <RefreshCw aria-hidden />
                {t('buyer.rfq.award.requote')}
              </Button>
              <Button disabled={!current.length} onClick={submit}>
                <Gavel aria-hidden />
                {t('buyer.rfq.award.submit')}
              </Button>
            </>
          ) : undefined,
        }}
        state={state}
        above={
          awardError ? (
            <Notice tone='danger' layout='banner' title={awardError.title}>
              {awardError.description}
            </Notice>
          ) : attempted && firstIssue ? (
            <Notice
              tone='danger'
              layout='banner'
              title={t('buyer.rfq.errors.withCode', { title: t(`buyer.rfq.errors.${firstIssue.code}.title`), status: 422, code: firstIssue.code })}
            >
              {issueText(firstIssue)}
            </Notice>
          ) : attempted && firstUnmapped ? (
            <Notice
              tone='danger'
              layout='banner'
              title={t('buyer.rfq.errors.withCode', { title: t('buyer.rfq.errors.FREE_TEXT_UNMAPPED.title'), status: 422, code: 'FREE_TEXT_UNMAPPED' })}
            >
              {t('buyer.rfq.errors.FREE_TEXT_UNMAPPED.description', { name: firstUnmapped.name })}
            </Notice>
          ) : reAward ? (
            <Notice tone='info' layout='banner' title={t('buyer.rfq.award.reAwardTitle')}>
              {t('buyer.rfq.award.reAwardText')}
            </Notice>
          ) : undefined
        }
        asideLabel={t('buyer.rfq.award.orders.title', { count: summary.orders.length })}
        aside={
          allowed && current.length ? (
            <>
              <Section title={t('buyer.rfq.award.orders.title', { count: summary.orders.length })} contentClassName='flex flex-col gap-4'>
                <ul className='flex flex-col divide-y divide-border'>
                  {summary.orders.map((order) => (
                    <li key={order.sellerId} className='flex items-start gap-3 py-3 first:pt-0 last:pb-0'>
                      <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                        <Store aria-hidden className='size-4' />
                      </span>
                      <div className='flex min-w-0 flex-1 flex-col'>
                        <span className='type-body-strong truncate text-foreground'>{order.sellerName}</span>
                        <span className='type-caption truncate text-muted-foreground'>
                          {t('buyer.rfq.common.lines', { count: order.lines.length })} · {locationLabel(deliveryLocation)}
                        </span>
                      </div>
                      <div className='flex shrink-0 flex-col items-end'>
                        <span className='type-body-strong tabular-nums text-foreground'>{formatMoney(order.net)}</span>
                        <span className='type-caption text-muted-foreground'>{t('buyer.rfq.award.orders.delivery', { amount: formatMoney(order.deliveryNet) })}</span>
                      </div>
                    </li>
                  ))}
                </ul>
                <TotalsList
                  rows={[]}
                  totals={[
                    { label: t('buyer.rfq.award.totals.net'), value: <Amount>{formatMoney(summary.net)}</Amount> },
                    { label: t('buyer.rfq.award.totals.vat'), value: <Amount>{formatMoney(summary.vat)}</Amount> },
                    { label: t('buyer.rfq.award.totals.gross'), value: <Amount>{formatMoney(summary.gross)}</Amount> },
                    ...(savings !== null && mode === 'PerItem' ? [{ label: t('buyer.rfq.award.totals.savings'), value: <Amount>{formatMoney(fromCents(savings))}</Amount> }] : []),
                  ]}
                />
              </Section>
              <InfoNote icon={Clock}>
                {rfq.deliveryRequote ? t('buyer.rfq.award.quoteNoteFresh', { date: formatDateTime(rfq.deliveryRequote.at).replace(/\.\d{4}/, '') }) : t('buyer.rfq.award.quoteNote')}
              </InfoNote>
            </>
          ) : undefined
        }
      >
        {!allowed ? (
          <StateFrame
            type='empty'
            title={t(rfq.status === 'AWARDED' ? 'buyer.rfq.award.done' : 'buyer.rfq.award.notReady')}
            description={t(rfq.status === 'AWARDED' ? 'buyer.rfq.award.doneText' : 'buyer.rfq.award.notReadyText')}
            actions={
              <Link to={rfq.status === 'AWARDED' ? '/buyer/requests/$requestId/result' : '/buyer/requests/$requestId'} params={param} className={buttonVariants({ variant: 'outline' })}>
                {t(rfq.status === 'AWARDED' ? 'buyer.rfq.detail.result' : 'buyer.rfq.award.backToRequest')}
              </Link>
            }
          />
        ) : !shownLines.length ? (
          <StateFrame type='empty' title={t('buyer.rfq.compare.empty.title')} description={t('buyer.rfq.compare.empty.text')} />
        ) : (
          <>
            <Section title={t('buyer.rfq.award.lines.title')} description={t('buyer.rfq.award.lines.description')} contentClassName='flex flex-col gap-4'>
              {shownLines.map((line) => {
                const entries = current.filter((p) => p.rfqLineId === line.id);
                const awarded = sums[line.id] ?? 0;
                const over = awarded > line.quantity;
                const candidates = splitAllowed ? splitCandidates(rfq, current, line.id) : [];
                return (
                  <div key={line.id} data-slot='award-line' data-line-id={line.id} className='flex flex-col gap-2'>
                    {entries.map((entry) => {
                      const bid = rfq.bids.find((b) => b.sellerId === entry.sellerId)!;
                      const bidLine = bidLineFor(bid, line.id)!;
                      const issue = awardEntryIssue(rfq, entry);
                      return (
                        <AwardAllocationRow
                          key={`${line.id}:${entry.sellerId}`}
                          className={line.source === 'DESCRIPTIVE' ? 'lg:flex-wrap' : 'lg:flex-wrap xl:flex-nowrap'}
                          title={line.name}
                          sku={line.gtin ?? undefined}
                          freeText={line.source === 'DESCRIPTIVE'}
                          supplierName={
                            <span className='flex flex-col items-end'>
                              <span>{bid.sellerName}</span>
                              {bidLine.substitute ? <span className='type-caption text-status-info-fg'>{t('domain.matrix.substitute', { name: bidLine.substitute.name })}</span> : null}
                            </span>
                          }
                          supplierLabel={entries.length > 1 || splitAllowed ? bid.sellerName : undefined}
                          quantity={entry.quantity}
                          onQuantityChange={(quantity) => update(line.id, entry.sellerId, { quantity: Math.max(1, Math.round(quantity) || 1) })}
                          requestedQuantity={line.quantity}
                          maxQuantity={bidLine.quantity}
                          unit={line.unit}
                          value={fromCents(toCents(bidLine.unitPrice) * entry.quantity)}
                          productOptions={productOptions(line.id, entry.sellerId)}
                          mappedProductId={entry.mappedProductId ?? undefined}
                          onMapProduct={(productId) => update(line.id, entry.sellerId, { mappedProductId: productId ?? null })}
                          error={
                            issue
                              ? t(issue.code === 'OFFER_QTY_RULE' ? 'buyer.rfq.award.split.belowMoq' : 'buyer.rfq.award.split.overOffer', { qty: qty(issue.limit, line.unit) })
                              : undefined
                          }
                          onRemove={splitAllowed ? () => setPlan(removeSplitEntry(current, line.id, entry.sellerId)) : undefined}
                          removeLabel={t('buyer.rfq.award.split.removeLabel', { seller: bid.sellerName, item: line.name })}
                        />
                      );
                    })}
                    {splitAllowed ? (
                      <div className='flex flex-wrap items-center justify-between gap-2 px-1'>
                        <span
                          data-slot='award-line-sum'
                          className={cn('type-caption tabular-nums', over ? 'type-caption-strong text-destructive' : awarded === line.quantity ? 'text-status-success-fg' : 'text-muted-foreground')}
                        >
                          {entries.length ? '' : `${t('buyer.rfq.award.split.notAwarded', { name: line.name })} · `}
                          {t('buyer.rfq.award.split.sum', { awarded: qty(awarded, line.unit), requested: qty(line.quantity, line.unit) })}
                          {over ? ` — ${t('buyer.rfq.award.split.over', { qty: qty(awarded - line.quantity, line.unit) })}` : ''}
                        </span>
                        {candidates.length ? (
                          <DropdownMenu>
                            <DropdownMenuTrigger asChild>
                              <Button variant='outline' size='sm' aria-label={t('buyer.rfq.award.split.addLabel', { item: line.name })}>
                                <Plus aria-hidden />
                                {t('buyer.rfq.award.split.add')}
                              </Button>
                            </DropdownMenuTrigger>
                            <DropdownMenuContent align='end'>
                              {candidates.map((bid) => {
                                const bidLine = bidLineFor(bid, line.id)!;
                                const params = { qty: qty(bidLine.quantity, line.unit), price: formatMoney(bidLine.unitPrice), moq: bidLine.moq ?? 0 };
                                return (
                                  <DropdownMenuItem key={bid.sellerId} onSelect={() => setPlan(addSplitEntry(rfq, current, line.id, bid.sellerId))}>
                                    <span className='flex flex-col'>
                                      <span className='type-body-strong'>{bid.sellerName}</span>
                                      <span className='type-caption text-muted-foreground'>{t(bidLine.moq != null ? 'buyer.rfq.award.split.candidateMoq' : 'buyer.rfq.award.split.candidate', params)}</span>
                                    </span>
                                  </DropdownMenuItem>
                                );
                              })}
                            </DropdownMenuContent>
                          </DropdownMenu>
                        ) : null}
                      </div>
                    ) : null}
                  </div>
                );
              })}
            </Section>
            {firstUnmapped ? (
              <Notice align='center'
                tone='danger'
                className='items-start'
                title={t('buyer.rfq.award.unmapped.title')}
                description={t('buyer.rfq.award.unmapped.text', { name: firstUnmapped.name, suggestion: suggestion ? t('buyer.rfq.award.unmapped.suggestion', { product: suggestion.label, seller: suggestion.description?.split(' ')[0] ?? '' }) : '' })}
                action={
                  suggestion ? (
                    <Button size='sm' variant='outline' onClick={() => update(firstUnmapped.id, unmapped[0]!.sellerId, { mappedProductId: suggestion.value })}>
                      {t('buyer.rfq.award.unmapped.action')}
                    </Button>
                  ) : undefined
                }
              />
            ) : null}
          </>
        )}
      </DetailPage>
      <ConfirmAwardDialog
        rfq={rfq}
        summary={summary}
        open={confirmDialog.open}
        onOpenChange={confirmDialog.onOpenChange}
        submitting={award.isPending}
        error={award.error}
        onConfirm={() =>
          award.mutate(
            { rfqId: rfq.id, plan: current, mode },
            {
              onSuccess: ({ orders }) => {
                toast.success(t('buyer.rfq.award.created', { count: orders.length }));
                void navigate({ to: '/buyer/requests/$requestId/result', params: param });
              },
              // Business errors are shown as the page banner (X1…X4); close the dialog so it is visible.
              onError: (error) => {
                if (isApiError(error)) confirmDialog.closeDialog();
              },
            },
          )
        }
      />
      <RequoteDialog rfq={rfq} plan={current} open={requoteDialog.open} onOpenChange={requoteDialog.onOpenChange} />
    </>
  );
}

/** DLG-117 Potwierdź przydział. 84: .01 Przydziel i utwórz zamówienia → SCR-121, .02 Wróć. */
function ConfirmAwardDialog({
  rfq,
  summary,
  open,
  onOpenChange,
  submitting,
  error,
  onConfirm,
}: {
  rfq: BuyerRfq;
  summary: PlanSummary;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  submitting: boolean;
  error: unknown;
  onConfirm: () => void;
}) {
  const { t } = useTranslation();
  const deliveryLocation = useDeliveryLocationsQuery().data?.[0];
  const columns = React.useMemo<DataTableColumn<PlanOrder>[]>(
    () => [
      {
        id: 'seller',
        header: t('buyer.rfq.confirmDialog.table.seller'),
        meta: { label: t('buyer.rfq.confirmDialog.table.seller'), mobile: 'title' },
        cell: ({ row }) => `${row.original.sellerName} · ${cityOf(deliveryLocation)}`,
      },
      {
        id: 'lines',
        header: t('buyer.rfq.confirmDialog.table.lines'),
        meta: { label: t('buyer.rfq.confirmDialog.table.lines'), width: '80px', type: 'number' },
        cell: ({ row }) => row.original.lines.length,
      },
      {
        id: 'gross',
        header: t('buyer.rfq.confirmDialog.table.gross'),
        meta: { label: t('buyer.rfq.confirmDialog.table.gross'), width: '130px', type: 'number', mobile: 'trailing' },
        cell: ({ row }) => <span className='type-body-strong tabular-nums'>{formatMoney(row.original.gross)}</span>,
      },
    ],
    [t, deliveryLocation],
  );
  const winners = new Set(summary.orders.map((o) => o.sellerId));
  const others = rfq.bids.filter((b) => !winners.has(b.sellerId)).map((b) => b.sellerName);
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.confirmDialog.title')}
      description={t('buyer.rfq.confirmDialog.description', { count: summary.orders.length })}
      submitLabel={
        <>
          <Gavel aria-hidden />
          {t('buyer.rfq.confirmDialog.submit')}
        </>
      }
      cancelLabel={t('buyer.rfq.confirmDialog.back')}
      submitting={submitting}
      error={error && !isApiError(error) ? rfqErrorCopy(t, error) : null}
      onSubmit={onConfirm}
    >
      <DataTable label={t('buyer.rfq.confirmDialog.table.label')} columns={columns} data={summary.orders} getRowId={(o) => o.sellerId} density='compact' />
      <KeyValueList
        items={[
          { label: t('buyer.rfq.confirmDialog.gross'), value: <span className='type-heading-3 tabular-nums'>{formatMoney(summary.gross)}</span> },
          { label: t('buyer.rfq.confirmDialog.payment'), value: t('buyer.rfq.confirmDialog.paymentValue') },
          ...(others.length ? [{ label: t('buyer.rfq.confirmDialog.others'), value: t('buyer.rfq.confirmDialog.othersValue', { sellers: others.join(', ') }) }] : []),
        ]}
      />
      <InfoNote icon={Info}>{t('buyer.rfq.confirmDialog.note')}</InfoNote>
    </FormDialog>
  );
}

type RequoteTableRow = { id: string; label: string; fromBid: string; current: string; diff: number; total?: boolean };

/** DLG-116 Nowa wycena dostawy. 84: .01 Akceptuj. */
function RequoteDialog({ rfq, plan, open, onOpenChange }: { rfq: BuyerRfq; plan: AwardPlanLine[]; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const requote = useRfqRequoteMutation();
  const accept = useAcceptRfqRequoteMutation();
  const [rows, setRows] = React.useState<DeliveryRequoteRow[] | null>(null);

  React.useEffect(() => {
    if (!open) return;
    setRows(null);
    accept.reset();
    requote.mutate({ rfqId: rfq.id, plan }, { onSuccess: setRows });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const tableRows: RequoteTableRow[] = React.useMemo(() => {
    if (!rows) return [];
    const sum = (key: 'fromBid' | 'current') => rows.reduce((total, row) => total + toCents(row[key]), 0);
    return [
      ...rows.map((row) => ({
        id: row.sellerId,
        label: `${row.sellerName.split(' ')[0]} · ${t('buyer.rfq.common.lines', { count: row.linesCount })}`,
        fromBid: row.fromBid,
        current: row.current,
        diff: toCents(row.current) - toCents(row.fromBid),
      })),
      { id: 'total', label: t('buyer.rfq.requoteDialog.total'), fromBid: fromCents(sum('fromBid')), current: fromCents(sum('current')), diff: sum('current') - sum('fromBid'), total: true },
    ];
  }, [rows, t]);

  const columns = React.useMemo<DataTableColumn<RequoteTableRow>[]>(
    () => [
      {
        id: 'order',
        header: t('buyer.rfq.requoteDialog.table.order'),
        meta: { label: t('buyer.rfq.requoteDialog.table.order'), mobile: 'title' },
        cell: ({ row }) => <span className={row.original.total ? 'type-body-strong' : undefined}>{row.original.label}</span>,
      },
      {
        id: 'fromBid',
        header: t('buyer.rfq.requoteDialog.table.fromBid'),
        meta: { label: t('buyer.rfq.requoteDialog.table.fromBid'), width: '110px', type: 'number' },
        cell: ({ row }) => formatMoney(row.original.fromBid),
      },
      {
        id: 'current',
        header: t('buyer.rfq.requoteDialog.table.current'),
        meta: { label: t('buyer.rfq.requoteDialog.table.current'), width: '110px', type: 'number' },
        cell: ({ row }) => formatMoney(row.original.current),
      },
      {
        id: 'diff',
        header: t('buyer.rfq.requoteDialog.table.diff'),
        meta: { label: t('buyer.rfq.requoteDialog.table.diff'), width: '110px', type: 'number', mobile: 'trailing' },
        cell: ({ row }) => signed(row.original.diff),
      },
    ],
    [t],
  );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.rfq.requoteDialog.title')}
      description={t('buyer.rfq.requoteDialog.description')}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('buyer.rfq.requoteDialog.submit')}
        </>
      }
      submitting={accept.isPending}
      submitDisabled={!rows}
      error={rfqErrorCopy(t, requote.error ?? accept.error)}
      onSubmit={() => {
        if (!rows) return;
        accept.mutate(
          { rfqId: rfq.id, rows },
          {
            onSuccess: () => {
              toast.success(t('buyer.rfq.requoteDialog.done'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <DataTable label={t('buyer.rfq.requoteDialog.table.label')} columns={columns} data={tableRows} getRowId={(row) => row.id} density='compact' loading={requote.isPending || (!rows && !requote.error)} loadingRows={3} />
      <InfoNote icon={Clock}>{t('buyer.rfq.requoteDialog.note')}</InfoNote>
    </FormDialog>
  );
}
