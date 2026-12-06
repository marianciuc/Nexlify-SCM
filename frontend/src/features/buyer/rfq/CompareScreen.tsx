import { useNavigate } from '@tanstack/react-router';
import {
  ArrowDown,
  ArrowUp,
  CircleCheck,
  Gavel,
  Info,
  MessagesSquare,
  Percent,
  ShieldCheck,
  SlidersHorizontal,
  Timer,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  awardable,
  bestSplit,
  bestWhole,
  bidDeliveryCents,
  bidGoodsCents,
  bidLandedTotal,
  bidLineFor,
  deviationPct,
  effectivePlan,
  fromCents,
  isFullBid,
  landedUnitPrice,
  planSummary,
  scoreBids,
  targetTotal,
  toCents,
  useBuyerRfqQuery,
  useRfqEvaluationMutation,
  type AwardPlanLine,
  type BuyerAwardMode,
  type BuyerBid,
  type BuyerRfq,
} from '@/api/rfq';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import {
  cellKey,
  ComparisonMatrix,
  type MatrixOffer,
  type MatrixRow,
  type MatrixSupplier,
} from '@/components/domain/rfq/ComparisonMatrix';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink, backLinkClass } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatDateTime, formatDelta, formatMoney, formatQuantity } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';
import { StateFrame } from '@/patterns/StateFrame';

import { BidDetailSheet, CounterDialog, WeightsSheet } from './CompareOverlays';
import { briefLineName, canCompare, rfqErrorCopy, rfqPageState } from './shared';

const weight = (value: number) => value.toFixed(2).replace('.', ',');
const shortDateTime = (iso: string) => formatDateTime(iso).replace(/\.\d{4}/, '');

/** Seller the counter-offer goes to by default: the shortlisted one, else the highest score. */
function defaultCounterSeller(rfq: BuyerRfq, scores: Record<string, number>): string | undefined {
  const candidates = rfq.bids.filter(awardable);
  return (candidates.find((b) => rfq.shortlist.includes(b.sellerId)) ?? [...candidates].sort((a, b) => (scores[b.sellerId] ?? 0) - (scores[a.sellerId] ?? 0))[0])?.sellerId;
}

/**
 * SCR-119 Porównanie ofert (PF-02 steps 14–20). 84: .01 mode switch, .02 → DRW-102, .03 → DRW-103,
 * .04 shortlist, .05 → DLG-115, .06 → SCR-120.
 */
export function CompareScreen({ requestId, dialog, sellerId }: { requestId: string; dialog?: string; sellerId?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerRfqQuery(requestId);
  const evaluate = useRfqEvaluationMutation();
  const rfq = query.data ?? null;
  const state = rfqPageState(query, t, () => navigate({ to: '/buyer/requests' }));

  const setOverlay = (next: string | undefined, seller?: string) =>
    navigate({
      to: '/buyer/requests/$requestId/compare',
      params: { requestId },
      search: (prev) => ({ ...prev, dialog: next, seller: next ? (seller ?? prev.seller) : undefined }),
      replace: Boolean(dialog),
      resetScroll: false,
    });

  const scores = React.useMemo(() => (rfq ? scoreBids(rfq.lines, rfq.bids, rfq.weights) : {}), [rfq]);

  if (!rfq) {
    return (
      <DetailPage header={{ eyebrow: <BackLink to='/buyer/requests'>{t('buyer.rfq.list.title')}</BackLink>, title: t('buyer.rfq.compare.title') }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const param = { requestId: rfq.number };
  const mode: BuyerAwardMode = rfq.awardPerLine ? rfq.mode : 'Total';
  const plan = effectivePlan(rfq);
  const summary = planSummary(rfq, plan);
  const whole = bestWhole(rfq.lines, rfq.bids);
  const split = bestSplit(rfq.lines, rfq.bids);
  const target = targetTotal(rfq.lines);
  const deadlinePassed = rfq.deadline ? new Date(rfq.deadline).getTime() <= Date.now() : true;
  const readOnly = !canCompare(rfq);
  const expired = rfq.bids.filter((b) => b.expired);
  const counterSeller = sellerId ?? defaultCounterSeller(rfq, scores);
  const sheetBid = rfq.bids.find((b) => b.sellerId === sellerId) ?? rfq.bids[0];

  const patch = (change: { mode?: BuyerAwardMode; plan?: AwardPlanLine[] | null; shortlist?: string[] }) =>
    evaluate.mutate({ rfqId: rfq.id, ...change }, {
      onError: (error) => {
        const copy = rfqErrorCopy(t, error);
        if (copy && !isPlanRestriction(error)) toast.error(copy.title);
      },
    });

  const suppliers: MatrixSupplier[] = rfq.bids.map((bid) => ({
    id: bid.sellerId,
    name: bid.sellerName,
    shortlisted: rfq.shortlist.includes(bid.sellerId),
    meta: (
      <span className='flex flex-col items-start gap-1'>
        <span>{t('buyer.rfq.compare.supplierMeta', { score: scores[bid.sellerId] ?? 0, count: bid.leadTimeDays })}</span>
        <button type='button' className={`${backLinkClass} type-caption-strong`} onClick={() => void setOverlay('DRW-103', bid.sellerId)}>
          {t('buyer.rfq.compare.details')}
        </button>
      </span>
    ),
  }));

  const offerOf = (bid: BuyerBid, lineId: string): MatrixOffer | null => {
    const line = rfq.lines.find((l) => l.id === lineId)!;
    const bidLine = bidLineFor(bid, lineId);
    if (!bidLine) return null;
    return {
      unitPrice: bidLine.unitPrice,
      quantity: bidLine.quantity,
      requestedQuantity: line.quantity,
      landedUnitPrice: landedUnitPrice(bid, bidLine),
      deviation: deviationPct(bidLine.unitPrice, line.targetPrice),
      substitute: bidLine.substitute ? t('buyer.rfq.compare.substituteFactor', { name: bidLine.substitute.name }) : undefined,
      expired: bid.expired,
      unit: line.unit,
    };
  };

  const rows: MatrixRow[] = rfq.lines.map((line) => ({
    id: line.id,
    label: (
      <span className='flex flex-col gap-0.5'>
        <span className='type-body-strong text-foreground'>{line.source === 'DESCRIPTIVE' ? t('buyer.rfq.compare.descriptiveLine', { name: line.name }) : line.name}</span>
        <span className='type-caption text-muted-foreground'>
          {line.targetPrice
            ? t('buyer.rfq.compare.lineTarget', { qty: formatQuantity(line.quantity, line.unit), price: formatMoney(line.targetPrice) })
            : formatQuantity(line.quantity, line.unit)}
        </span>
      </span>
    ),
    offers: Object.fromEntries(rfq.bids.map((bid) => [bid.sellerId, offerOf(bid, line.id)])),
  }));

  const totalRow: MatrixRow = {
    id: 'total',
    label: (
      <span className='flex flex-col gap-0.5'>
        <span className='type-body-strong text-foreground'>{t('buyer.rfq.compare.totalRow', { count: rfq.lines.length })}</span>
        <span className='type-caption text-muted-foreground'>{t('buyer.rfq.compare.target', { amount: formatMoney(target) })}</span>
      </span>
    ),
    offers: Object.fromEntries(
      rfq.bids.map((bid) => {
        const quoted = rfq.lines.filter((l) => bidLineFor(bid, l.id)).length;
        const quotedTarget = targetTotal(rfq.lines.filter((l) => bidLineFor(bid, l.id)));
        const offer: MatrixOffer = {
          unitPrice: fromCents(bidGoodsCents(bid)),
          quantity: quoted,
          requestedQuantity: rfq.lines.length,
          landedUnitPrice: bidLandedTotal(bid),
          deviation: deviationPct(fromCents(bidGoodsCents(bid)), quotedTarget),
          expired: bid.expired,
          unit: t('buyer.rfq.compare.linesUnit'),
        };
        return [bid.sellerId, offer];
      }),
    ),
  };

  const totals = Object.fromEntries(rfq.bids.map((bid) => [bid.sellerId, bidLandedTotal(bid)]));
  const totalsMeta = Object.fromEntries(
    rfq.bids.map((bid) => {
      const quoted = rfq.lines.filter((l) => bidLineFor(bid, l.id)).length;
      return [
        bid.sellerId,
        isFullBid(rfq.lines, bid)
          ? t('buyer.rfq.compare.totalFull', { amount: formatMoney(fromCents(bidDeliveryCents(bid))) })
          : t('buyer.rfq.compare.totalPartial', { count: quoted, total: rfq.lines.length }),
      ];
    }),
  );

  const selectCell = (rowId: string, supplierId: string) => {
    if (readOnly) return;
    const bid = rfq.bids.find((b) => b.sellerId === supplierId);
    if (!bid || !awardable(bid)) return;
    if (mode === 'Total') {
      if (!isFullBid(rfq.lines, bid)) return toast.warning(t('buyer.rfq.compare.notFull', { seller: bid.sellerName }));
      return patch({ plan: rfq.lines.map((l) => ({ rfqLineId: l.id, sellerId: supplierId, quantity: l.quantity, mappedProductId: null })) });
    }
    const line = rfq.lines.find((l) => l.id === rowId)!;
    const previous = plan.find((p) => p.rfqLineId === rowId);
    const entry: AwardPlanLine = {
      rfqLineId: rowId,
      sellerId: supplierId,
      quantity: Math.min(line.quantity, bidLineFor(bid, rowId)?.quantity ?? line.quantity),
      mappedProductId: previous?.sellerId === supplierId ? previous.mappedProductId : null,
    };
    patch({ plan: [...plan.filter((p) => p.rfqLineId !== rowId), entry].sort((a, b) => rfq.lines.findIndex((l) => l.id === a.rfqLineId) - rfq.lines.findIndex((l) => l.id === b.rfqLineId)) });
  };

  const selected = mode === 'Total' ? (plan[0] ? [cellKey('total', plan[0].sellerId)] : []) : plan.map((p) => cellKey(p.rfqLineId, p.sellerId));
  const planIsBest = toCents(summary.net) === toCents(mode === 'Total' ? whole?.total : split?.total);
  const wholeSeller = rfq.bids.find((b) => b.sellerId === whole?.sellerId);
  const versus = mode === 'PerItem' && whole ? toCents(summary.net) - toCents(whole.total) : mode === 'Total' && split ? toCents(summary.net) - toCents(split.total) : null;
  const substitutes = plan.flatMap((p) => {
    const bidLine = rfq.bids.find((b) => b.sellerId === p.sellerId)?.lines.find((l) => l.rfqLineId === p.rfqLineId);
    return bidLine?.substitute ? [bidLine.substitute] : [];
  });
  const counter = rfq.counter;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: (
            <BackLink to='/buyer/requests/$requestId' params={param}>{rfq.number}</BackLink>
          ),
          title: t('buyer.rfq.compare.title'),
          status: <StatusChip machine='rfq' status={rfq.status} size='md' label={t(`buyer.rfq.status.${rfq.status}`)} />,
          meta: [
            rfq.title,
            rfq.number,
            rfq.deadline ? t(deadlinePassed ? 'buyer.rfq.compare.deadlinePassed' : 'buyer.rfq.compare.deadline', { date: shortDateTime(rfq.deadline) }) : null,
            t('buyer.rfq.common.bids', { count: rfq.bids.length }),
          ]
            .filter(Boolean)
            .join(' · '),
          actions: (
            <>
              <Button variant='ghost' onClick={() => void setOverlay('DRW-102')}>
                <SlidersHorizontal aria-hidden />
                {t('buyer.rfq.compare.weights')}
              </Button>
              <Button variant='outline' disabled={readOnly || !counterSeller} onClick={() => void setOverlay('DLG-115', counterSeller)}>
                <MessagesSquare aria-hidden />
                {t('buyer.rfq.compare.counter')}
              </Button>
              <Button disabled={readOnly || !plan.length} onClick={() => navigate({ to: '/buyer/requests/$requestId/award', params: param })}>
                <Gavel aria-hidden />
                {t('buyer.rfq.compare.toAward')}
              </Button>
            </>
          ),
        }}
        state={state}
        // Three seller columns fit next to a 320 px summary at 1440.
        layoutClassName='lg:grid-cols-[minmax(0,1fr)_320px]'
        above={
          rfq.bids.length ? (
            <div className='flex flex-col gap-4'>
              {rfq.status === 'PUBLISHED' ? (
                <Notice tone='warning' layout='banner' title={t('buyer.rfq.compare.sealedTitle')}>
                  {t('buyer.rfq.compare.sealedText')}
                </Notice>
              ) : null}
              {expired.map((bid) => (
                <Notice key={bid.id} tone='warning' layout='banner' icon={TriangleAlert} title={t('buyer.rfq.compare.expiredTitle')}>
                  {t('buyer.rfq.compare.expiredText', { seller: bid.sellerName, date: bid.validUntil ? shortDateTime(bid.validUntil) : '' })}
                </Notice>
              ))}
              <div className='flex flex-wrap items-center justify-between gap-3'>
                <Tabs value={mode} onValueChange={(v) => v !== mode && patch({ mode: v as BuyerAwardMode })}>
                  <TabsList variant='line' aria-label={t('buyer.rfq.compare.modeLabel')}>
                    <TabsTrigger value='Total' disabled={readOnly}>
                      {t('buyer.rfq.compare.mode.Total')}
                    </TabsTrigger>
                    <TabsTrigger value='PerItem' disabled={readOnly || !rfq.awardPerLine}>
                      {t('buyer.rfq.compare.mode.PerItem')}
                    </TabsTrigger>
                  </TabsList>
                </Tabs>
                <div className='flex flex-wrap gap-2'>
                  <StatusChip tone='neutral' icon={Percent} label={t('buyer.rfq.weights.chip.price', { value: weight(rfq.weights.price) })} />
                  <StatusChip tone='neutral' icon={Timer} label={t('buyer.rfq.weights.chip.leadTime', { value: weight(rfq.weights.leadTime) })} />
                  <StatusChip tone='neutral' icon={CircleCheck} label={t('buyer.rfq.weights.chip.completeness', { value: weight(rfq.weights.completeness) })} />
                  <StatusChip tone='neutral' icon={ShieldCheck} label={t('buyer.rfq.weights.chip.reliability', { value: weight(rfq.weights.reliability) })} />
                </div>
              </div>
            </div>
          ) : null
        }
        asideLabel={t('buyer.rfq.compare.best.title')}
        aside={
          rfq.bids.length ? (
            <>
              <Section title={t(planIsBest ? 'buyer.rfq.compare.best.title' : 'buyer.rfq.compare.best.custom')} contentClassName='flex flex-col gap-3'>
                <div className='flex flex-col gap-0.5'>
                  <span className='type-caption text-muted-foreground'>{t(`buyer.rfq.compare.mode.${mode}`)}</span>
                  <span className='type-heading-2 tabular-nums text-foreground'>{formatMoney(summary.net)}</span>
                  {versus !== null ? (
                    <span className='type-caption text-muted-foreground'>
                      {mode === 'PerItem'
                        ? t('buyer.rfq.compare.best.vsWhole', { delta: formatMoney(fromCents(versus)).replace(/^-/, '−'), seller: wholeSeller?.sellerName.split(' ')[0] ?? '' })
                        : t('buyer.rfq.compare.best.vsSplit', { delta: `${versus > 0 ? '+' : ''}${formatMoney(fromCents(versus)).replace(/^-/, '−')}` })}
                    </span>
                  ) : null}
                </div>
                <KeyValueList
                  items={plan.map((p) => {
                    const line = rfq.lines.find((l) => l.id === p.rfqLineId)!;
                    const bid = rfq.bids.find((b) => b.sellerId === p.sellerId)!;
                    return { id: p.rfqLineId, label: briefLineName(line.name), value: `${bid.sellerName}${bidLineFor(bid, p.rfqLineId)?.substitute ? ' *' : ''}` };
                  })}
                />
                {summary.uncovered.length ? (
                  <p className='type-caption text-status-warning-fg'>{t('buyer.rfq.compare.best.uncovered', { names: summary.uncovered.map((l) => briefLineName(l.name)).join(', ') })}</p>
                ) : null}
                <div className='border-t border-border pt-2'>
                  <KeyValueList
                    items={[
                      { label: t('buyer.rfq.compare.best.orders'), value: summary.orders.length },
                      { label: t('buyer.rfq.compare.best.deviation'), value: formatDelta(deviationPct(summary.net, targetTotal(rfq.lines.filter((l) => plan.some((p) => p.rfqLineId === l.id))))) },
                    ]}
                  />
                </div>
                {substitutes.map((s) => (
                  <InfoNote key={s.name} icon={Info}>
                    {t('buyer.rfq.compare.best.substituteNote', { name: s.name, reason: s.reason })}
                  </InfoNote>
                ))}
              </Section>
              <Section title={t('buyer.rfq.compare.legend.title')} contentClassName='flex flex-col items-start gap-2'>
                <StatusChip tone='success' icon={ArrowDown} label={t('buyer.rfq.compare.legend.below')} />
                <StatusChip tone='warning' icon={ArrowUp} label={t('buyer.rfq.compare.legend.upTo')} />
                <StatusChip tone='danger' icon={TriangleAlert} label={t('buyer.rfq.compare.legend.above')} />
              </Section>
            </>
          ) : undefined
        }
        below={
          counter && counter.status === 'OPEN' ? (
            <Notice tone='info' title={t('buyer.rfq.compare.negotiation.title', { seller: counter.sellerName })}>
              {t('buyer.rfq.compare.negotiation.text', {
                lines: counter.lines.map((l) => `${briefLineName(l.name).toLowerCase()} (${formatMoney(l.buyerPrice)})`).join(', '),
                sent: shortDateTime(counter.createdAt),
                due: shortDateTime(counter.dueAt),
              })}
            </Notice>
          ) : counter && counter.status === 'ANSWERED' ? (
            <Notice tone='success' title={t('buyer.rfq.compare.negotiation.answeredTitle', { seller: counter.sellerName })}>
              {t('buyer.rfq.compare.negotiation.answeredText')}
            </Notice>
          ) : counter && counter.status === 'EXPIRED' ? (
            <Notice tone='warning' title={t('buyer.rfq.compare.negotiation.expiredTitle', { seller: counter.sellerName })}>
              {t('buyer.rfq.compare.negotiation.expiredText')}
            </Notice>
          ) : undefined
        }
      >
        {rfq.bids.length === 0 ? (
          <StateFrame
            type='empty'
            title={t('buyer.rfq.compare.empty.title')}
            description={t('buyer.rfq.compare.empty.text')}
            actions={
              <Button variant='outline' onClick={() => navigate({ to: '/buyer/requests/$requestId', params: param, search: { dialog: 'DLG-113' } })}>
                {t('buyer.rfq.detail.cancel')}
              </Button>
            }
          />
        ) : (
          <ComparisonMatrix
            mode={mode}
            suppliers={suppliers}
            rows={rows}
            totalRow={totalRow}
            totals={totals}
            totalsMeta={totalsMeta}
            totalsLabelMeta={t('buyer.rfq.compare.target', { amount: formatMoney(target) })}
            bestTotalSupplierId={whole?.sellerId}
            selected={selected}
            onCellSelect={readOnly ? undefined : selectCell}
            onToggleShortlist={
              readOnly ? undefined : (id) => patch({ shortlist: rfq.shortlist.includes(id) ? rfq.shortlist.filter((s) => s !== id) : [...rfq.shortlist, id] })
            }
            label={t('buyer.rfq.compare.matrixLabel', { title: rfq.title })}
          />
        )}
      </DetailPage>
      <WeightsSheet rfq={rfq} open={dialog === 'DRW-102'} onOpenChange={(open) => void setOverlay(open ? 'DRW-102' : undefined)} />
      {sheetBid ? (
        <BidDetailSheet
          rfq={rfq}
          bid={sheetBid}
          open={dialog === 'DRW-103'}
          onOpenChange={(open) => void setOverlay(open ? 'DRW-103' : undefined)}
          onCounter={readOnly ? undefined : () => void setOverlay('DLG-115', sheetBid.sellerId)}
        />
      ) : null}
      <CounterDialog
        rfq={rfq}
        bid={rfq.bids.find((b) => b.sellerId === counterSeller) ?? null}
        open={dialog === 'DLG-115'}
        onOpenChange={(open) => void setOverlay(open ? 'DLG-115' : undefined)}
      />
    </>
  );
}

