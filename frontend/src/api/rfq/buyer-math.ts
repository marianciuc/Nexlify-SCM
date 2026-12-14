import type { AwardPlanLine, BuyerAwardMode, BuyerBid, BuyerBidLine, BuyerRfq, BuyerRfqLine, ScoreWeights } from './buyer-types';
import { fromCents, toCents } from './seller-math';

/** Platform defaults of DRW-102: cena / termin / kompletność / niezawodność. */
export const DEFAULT_WEIGHTS: ScoreWeights = { price: 0.6, leadTime: 0.15, completeness: 0.15, reliability: 0.1 };
/** Substitute penalty (82 SCR-119: ocena × 0,95). */
export const SUBSTITUTE_FACTOR = 0.95;
/** Sellers below this reliability cannot bid (REQ-024). */
export const MIN_SELLER_RELIABILITY = 40;
export const VAT_RATE = 23;

export const weightsSum = (w: ScoreWeights): number => Math.round((w.price + w.leadTime + w.completeness + w.reliability) * 100) / 100;
export const weightsValid = (w: ScoreWeights): boolean => weightsSum(w) === 1;

type LineRef = Pick<BuyerRfqLine, 'id' | 'quantity' | 'targetPrice'>;

export const bidLineFor = (bid: BuyerBid, lineId: string): BuyerBidLine | undefined => bid.lines.find((l) => l.rfqLineId === lineId && l.quantity > 0);

const lineCents = (line: BuyerBidLine, quantity = line.quantity): number => toCents(line.unitPrice) * quantity;

/** Goods value of a bid (all offered lines, or a subset), in grosze. */
export function bidGoodsCents(bid: BuyerBid, lineIds?: ReadonlyArray<string>): number {
  return bid.lines.reduce((sum, l) => (l.quantity > 0 && (!lineIds || lineIds.includes(l.rfqLineId)) ? sum + lineCents(l) : sum), 0);
}

/**
 * Delivery quote for a subset of the bid's lines (the award re-quotes per future order). All offered lines →
 * the quoted total; otherwise fixed part + part per line when the quote carries the split, else an estimate
 * `total × (0,6 + 0,4 × value share)`.
 */
export function bidDeliveryCents(bid: BuyerBid, lineIds?: ReadonlyArray<string>): number {
  const offered = bid.lines.filter((l) => l.quantity > 0).map((l) => l.rfqLineId);
  const subset = lineIds ? offered.filter((id) => lineIds.includes(id)) : offered;
  if (!subset.length) return 0;
  if (subset.length === offered.length) return toCents(bid.delivery.total);
  const { base, perLine } = bid.delivery;
  if (base !== undefined && perLine) return toCents(base) + subset.reduce((sum, id) => sum + toCents(perLine[id] ?? '0'), 0);
  const all = bidGoodsCents(bid);
  const share = all ? bidGoodsCents(bid, subset) / all : 0;
  return Math.round(toCents(bid.delivery.total) * (0.6 + 0.4 * share));
}

/** Landed total of the whole bid (goods + delivery). */
export const bidLandedTotal = (bid: BuyerBid): string => fromCents(bidGoodsCents(bid) + bidDeliveryCents(bid));

/** Landed unit price: unit price + the line's share of delivery (proportional to line value). */
export function landedUnitPrice(bid: BuyerBid, line: BuyerBidLine): string {
  const goods = bidGoodsCents(bid);
  const factor = goods ? 1 + toCents(bid.delivery.total) / goods : 1;
  return (Math.round(toCents(line.unitPrice) * factor) / 100).toFixed(2);
}

/** Deviation of a unit price from the target in percent points, one decimal (`+6.3`). 0 when no target. */
export function deviationPct(price: string | number, target: string | number | null | undefined): number {
  const t = toCents(target);
  if (!target || !t) return 0;
  // Integer grosze avoid 6,25 → 6,2 float artefacts.
  return Math.round(((toCents(price) - t) * 1000) / t) / 10;
}

export const targetTotal = (lines: ReadonlyArray<LineRef>): string =>
  fromCents(lines.reduce((sum, l) => sum + toCents(l.targetPrice) * l.quantity, 0));

/** A bid that quotes every line in full quantity (eligible for "Całość"). */
export const isFullBid = (lines: ReadonlyArray<LineRef>, bid: BuyerBid): boolean =>
  lines.every((l) => (bidLineFor(bid, l.id)?.quantity ?? 0) >= l.quantity);

export const awardable = (bid: BuyerBid): boolean => !bid.expired && !bid.blocked && !['WITHDRAWN', 'REJECTED', 'EXPIRED', 'DRAFT'].includes(bid.status);

/**
 * Bid score 0–100 (SCR-119 "Ocena"): weighted price (best landed per line / mine, substitutes × 0,95),
 * lead time (shortest / mine), completeness (lines quoted) and seller reliability.
 */
export function scoreBids(lines: ReadonlyArray<LineRef>, bids: ReadonlyArray<BuyerBid>, weights: ScoreWeights): Record<string, number> {
  const valid = bids.filter(awardable);
  const minLead = Math.min(...valid.map((b) => b.leadTimeDays).filter((d) => d > 0), Number.POSITIVE_INFINITY);
  const bestLanded = new Map<string, number>();
  for (const line of lines) {
    const prices = valid.flatMap((b) => {
      const bidLine = bidLineFor(b, line.id);
      return bidLine ? [Number(landedUnitPrice(b, bidLine))] : [];
    });
    if (prices.length) bestLanded.set(line.id, Math.min(...prices));
  }
  const scores: Record<string, number> = {};
  for (const bid of bids) {
    const quoted = lines.map((l) => [l, bidLineFor(bid, l.id)] as const).filter((e): e is readonly [LineRef, BuyerBidLine] => Boolean(e[1]));
    const price = quoted.length
      ? quoted.reduce((sum, [l, bl]) => {
          const mine = Number(landedUnitPrice(bid, bl));
          const ratio = mine ? Math.min(1, (bestLanded.get(l.id) ?? mine) / mine) : 0;
          return sum + ratio * (bl.substitute ? SUBSTITUTE_FACTOR : 1);
        }, 0) / quoted.length
      : 0;
    const lead = bid.leadTimeDays > 0 && Number.isFinite(minLead) ? Math.min(1, minLead / bid.leadTimeDays) : 0;
    const completeness = lines.length ? quoted.length / lines.length : 0;
    const total = weights.price * price + weights.leadTime * lead + weights.completeness * completeness + weights.reliability * (bid.reliability / 100);
    scores[bid.sellerId] = Math.round(total * 100);
  }
  return scores;
}

export interface WholeOption {
  sellerId: string;
  total: string;
}

/** Cheapest full bid (landed). */
export function bestWhole(lines: ReadonlyArray<LineRef>, bids: ReadonlyArray<BuyerBid>): WholeOption | null {
  const full = bids.filter((b) => awardable(b) && isFullBid(lines, b));
  if (!full.length) return null;
  const best = full.reduce((a, b) => (toCents(bidLandedTotal(b)) < toCents(bidLandedTotal(a)) ? b : a));
  return { sellerId: best.sellerId, total: bidLandedTotal(best) };
}

/** Landed total of an assignment line → seller (delivery re-quoted per seller for its lines). */
export function assignmentTotalCents(lines: ReadonlyArray<LineRef>, bids: ReadonlyArray<BuyerBid>, assignment: Readonly<Record<string, string>>): number {
  let total = 0;
  const bySeller = new Map<string, string[]>();
  for (const line of lines) {
    const sellerId = assignment[line.id];
    if (!sellerId) continue;
    bySeller.set(sellerId, [...(bySeller.get(sellerId) ?? []), line.id]);
  }
  for (const [sellerId, ids] of bySeller) {
    const bid = bids.find((b) => b.sellerId === sellerId);
    if (!bid) continue;
    total += bidGoodsCents(bid, ids) + bidDeliveryCents(bid, ids);
  }
  return total;
}

const MAX_COMBINATIONS = 50_000;

/**
 * Cheapest per-line award ("Po pozycjach"): every line to one seller, delivery re-quoted per seller.
 * Exhaustive for small requests, greedy by landed unit price beyond `MAX_COMBINATIONS`.
 */
export function bestSplit(lines: ReadonlyArray<LineRef>, bids: ReadonlyArray<BuyerBid>): { assignment: Record<string, string>; total: string } | null {
  const valid = bids.filter(awardable);
  const options = lines.map((l) => valid.filter((b) => bidLineFor(b, l.id)).map((b) => b.sellerId));
  const coverable = lines.filter((_, i) => options[i]!.length > 0);
  if (!coverable.length) return null;
  const combos = options.reduce((n, o) => n * Math.max(1, o.length), 1);
  let best: Record<string, string> = {};
  if (combos > MAX_COMBINATIONS) {
    lines.forEach((l, i) => {
      const pick = options[i]!
        .map((id) => valid.find((b) => b.sellerId === id)!)
        .sort((a, b) => Number(landedUnitPrice(a, bidLineFor(a, l.id)!)) - Number(landedUnitPrice(b, bidLineFor(b, l.id)!)))[0];
      if (pick) best[l.id] = pick.sellerId;
    });
  } else {
    let bestTotal = Number.POSITIVE_INFINITY;
    const current: Record<string, string> = {};
    const walk = (i: number) => {
      if (i === lines.length) {
        const total = assignmentTotalCents(lines, valid, current);
        if (total < bestTotal) {
          bestTotal = total;
          best = { ...current };
        }
        return;
      }
      const line = lines[i]!;
      if (!options[i]!.length) return walk(i + 1);
      for (const sellerId of options[i]!) {
        current[line.id] = sellerId;
        walk(i + 1);
      }
      delete current[line.id];
    };
    walk(0);
  }
  return { assignment: best, total: fromCents(assignmentTotalCents(lines, valid, best)) };
}

/** Default plan for a mode: the best whole bid or the best per-line split. */
export function defaultPlan(rfq: Pick<BuyerRfq, 'lines' | 'bids'>, mode: BuyerAwardMode): AwardPlanLine[] {
  const assignment: Record<string, string> = {};
  if (mode === 'Total') {
    const whole = bestWhole(rfq.lines, rfq.bids);
    if (whole) rfq.lines.forEach((l) => (assignment[l.id] = whole.sellerId));
  } else {
    Object.assign(assignment, bestSplit(rfq.lines, rfq.bids)?.assignment ?? {});
  }
  return rfq.lines
    .filter((l) => assignment[l.id])
    .map((l) => {
      const bid = rfq.bids.find((b) => b.sellerId === assignment[l.id])!;
      return { rfqLineId: l.id, sellerId: bid.sellerId, quantity: Math.min(l.quantity, bidLineFor(bid, l.id)?.quantity ?? l.quantity), mappedProductId: null };
    });
}

export interface PlanOrderLine {
  line: BuyerRfqLine;
  bidLine: BuyerBidLine;
  quantity: number;
  /** Net line value. */
  value: string;
  mappedProductId: string | null;
}

export interface PlanOrder {
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  lines: PlanOrderLine[];
  goodsNet: string;
  deliveryNet: string;
  net: string;
  gross: string;
}

export interface PlanSummary {
  orders: PlanOrder[];
  net: string;
  vat: string;
  gross: string;
  /** Lines of the request the plan does not cover. */
  uncovered: BuyerRfqLine[];
}

const vatCents = (net: number) => Math.round((net * VAT_RATE) / 100);

/** Future orders of an award plan: one per seller, delivery re-quoted for its lines. */
export function planSummary(rfq: Pick<BuyerRfq, 'lines' | 'bids'>, plan: ReadonlyArray<AwardPlanLine>, deliveryOverride: Readonly<Record<string, string>> = {}): PlanSummary {
  const orders: PlanOrder[] = [];
  for (const entry of plan) {
    const line = rfq.lines.find((l) => l.id === entry.rfqLineId);
    const bid = rfq.bids.find((b) => b.sellerId === entry.sellerId);
    const bidLine = bid ? bidLineFor(bid, entry.rfqLineId) : undefined;
    if (!line || !bid || !bidLine) continue;
    let order = orders.find((o) => o.sellerId === bid.sellerId);
    if (!order) {
      order = { sellerId: bid.sellerId, sellerName: bid.sellerName, sellerCity: bid.sellerCity, lines: [], goodsNet: '0.00', deliveryNet: '0.00', net: '0.00', gross: '0.00' };
      orders.push(order);
    }
    order.lines.push({ line, bidLine, quantity: entry.quantity, value: fromCents(toCents(bidLine.unitPrice) * entry.quantity), mappedProductId: entry.mappedProductId });
  }
  let net = 0;
  for (const order of orders) {
    const bid = rfq.bids.find((b) => b.sellerId === order.sellerId)!;
    const goods = order.lines.reduce((sum, l) => sum + toCents(l.value), 0);
    const delivery = deliveryOverride[order.sellerId] !== undefined ? toCents(deliveryOverride[order.sellerId]) : bidDeliveryCents(bid, order.lines.map((l) => l.line.id));
    order.goodsNet = fromCents(goods);
    order.deliveryNet = fromCents(delivery);
    order.net = fromCents(goods + delivery);
    order.gross = fromCents(goods + delivery + vatCents(goods + delivery));
    net += goods + delivery;
  }
  // Largest order first (most lines), like the list of future orders in SCR-120 / DLG-117.
  orders.sort((a, b) => b.lines.length - a.lines.length || a.sellerName.localeCompare(b.sellerName));
  const covered = new Set(plan.map((p) => p.rfqLineId));
  return { orders, net: fromCents(net), vat: fromCents(vatCents(net)), gross: fromCents(net + vatCents(net)), uncovered: rfq.lines.filter((l) => !covered.has(l.id)) };
}

/** Number of bids quoting a line. */
export const lineBidCount = (bids: ReadonlyArray<BuyerBid>, lineId: string): number => bids.filter((b) => bidLineFor(b, lineId)).length;

/** Lines quoted by at least one bid. */
export const coveredLines = (rfq: Pick<BuyerRfq, 'lines' | 'bids'>): number => rfq.lines.filter((l) => lineBidCount(rfq.bids, l.id) > 0).length;

/** Lowest landed total among full bids, else among all (list column "Najlepsza (landed)"). */
export function bestLanded(rfq: Pick<BuyerRfq, 'lines' | 'bids'>): string | null {
  const valid = rfq.bids.filter(awardable);
  if (!valid.length) return null;
  const whole = bestWhole(rfq.lines, valid);
  if (whole) return whole.total;
  return fromCents(Math.min(...valid.map((b) => toCents(bidLandedTotal(b)))));
}

// ---------- SCR-120: split award by quantity (flow 43 §3, note 23 I11) ----------

/** I11 violation of an award plan: the backend answers the same code with 422 at `POST /award`. */
export interface AwardIssue {
  code: 'AWARD_QTY_EXCEEDED' | 'OFFER_QTY_RULE';
  rfqLineId: string;
  /** Set for a per-entry issue (bid quantity, MOQ); absent when the line total exceeds the requested quantity. */
  sellerId?: string;
  /** Bound broken: offered quantity, the offer MOQ or the requested quantity. */
  limit: number;
  quantity: number;
}

/** Σ awarded quantity per request line. */
export function awardedByLine(plan: ReadonlyArray<AwardPlanLine>): Record<string, number> {
  const sums: Record<string, number> = {};
  for (const p of plan) sums[p.rfqLineId] = (sums[p.rfqLineId] ?? 0) + p.quantity;
  return sums;
}

/** Per-entry I11 check: not more than the bid offers, not less than the offer MOQ (unknown MOQ → no check). */
export function awardEntryIssue(rfq: Pick<BuyerRfq, 'bids'>, entry: AwardPlanLine): AwardIssue | null {
  const bid = rfq.bids.find((b) => b.sellerId === entry.sellerId);
  const bidLine = bid ? bidLineFor(bid, entry.rfqLineId) : undefined;
  const base = { rfqLineId: entry.rfqLineId, sellerId: entry.sellerId, quantity: entry.quantity };
  if (!bidLine || entry.quantity > bidLine.quantity) return { ...base, code: 'AWARD_QTY_EXCEEDED', limit: bidLine?.quantity ?? 0 };
  if (bidLine.moq != null && entry.quantity < bidLine.moq) return { ...base, code: 'OFFER_QTY_RULE', limit: bidLine.moq };
  return null;
}

/** All I11 issues of a plan in request-line order: per entry first, then a line total above the requested quantity. */
export function awardPlanIssues(rfq: Pick<BuyerRfq, 'lines' | 'bids'>, plan: ReadonlyArray<AwardPlanLine>): AwardIssue[] {
  const sums = awardedByLine(plan);
  const issues: AwardIssue[] = [];
  for (const line of rfq.lines) {
    for (const entry of plan.filter((p) => p.rfqLineId === line.id)) {
      const issue = awardEntryIssue(rfq, entry);
      if (issue) issues.push(issue);
    }
    const awarded = sums[line.id] ?? 0;
    if (awarded > line.quantity) issues.push({ code: 'AWARD_QTY_EXCEEDED', rfqLineId: line.id, limit: line.quantity, quantity: awarded });
  }
  return issues;
}

/** Bids that can take (a part of) a line not yet given to them in the plan — "Dodaj sprzedawcę". */
export function splitCandidates(rfq: Pick<BuyerRfq, 'bids'>, plan: ReadonlyArray<AwardPlanLine>, lineId: string): BuyerBid[] {
  const taken = new Set(plan.filter((p) => p.rfqLineId === lineId).map((p) => p.sellerId));
  return rfq.bids.filter((b) => awardable(b) && !taken.has(b.sellerId) && bidLineFor(b, lineId));
}

/**
 * Adds a seller's bid to a line of the plan with the rest of the requested quantity (at least the offer MOQ,
 * at most what the bid offers). A descriptive line keeps the product it is already mapped to (none → unmapped).
 */
export function addSplitEntry(rfq: Pick<BuyerRfq, 'lines' | 'bids'>, plan: ReadonlyArray<AwardPlanLine>, lineId: string, sellerId: string): AwardPlanLine[] {
  const line = rfq.lines.find((l) => l.id === lineId);
  const bid = rfq.bids.find((b) => b.sellerId === sellerId);
  const bidLine = bid ? bidLineFor(bid, lineId) : undefined;
  if (!line || !bidLine || plan.some((p) => p.rfqLineId === lineId && p.sellerId === sellerId)) return [...plan];
  const rest = line.quantity - (awardedByLine(plan)[lineId] ?? 0);
  const quantity = Math.max(1, Math.min(bidLine.quantity, Math.max(rest, bidLine.moq ?? 1)));
  // the buyer maps a descriptive line explicitly (FREE_TEXT_UNMAPPED); a split entry follows the line's mapping
  const mapped = plan.find((p) => p.rfqLineId === lineId)?.mappedProductId ?? null;
  const entry: AwardPlanLine = { rfqLineId: lineId, sellerId, quantity, mappedProductId: mapped };
  // keep the entries of a line together (the screen groups them per line)
  const last = plan.map((p) => p.rfqLineId).lastIndexOf(lineId);
  return last < 0 ? [...plan, entry] : [...plan.slice(0, last + 1), entry, ...plan.slice(last + 1)];
}

/** Removes one (line, seller) entry from the plan. */
export const removeSplitEntry = (plan: ReadonlyArray<AwardPlanLine>, lineId: string, sellerId: string): AwardPlanLine[] =>
  plan.filter((p) => !(p.rfqLineId === lineId && p.sellerId === sellerId));
