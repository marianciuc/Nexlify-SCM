import { beforeEach, describe, expect, it } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import {
  addSplitEntry,
  awardedByLine,
  awardPlanIssues,
  awardRfq,
  bestSplit,
  bestWhole,
  CHEMPOL_ID,
  closeRfqNow,
  counterOfferFixtures,
  DEFAULT_WEIGHTS,
  deviationPct,
  effectivePlan,
  findBuyerRfq,
  listBuyerRfqs,
  patchRfqEvaluation,
  pf02RfqDraft,
  planSummary,
  publishRfq,
  removeSplitEntry,
  saveRfqDraft,
  scoreBids,
  sellerBidFixtures,
  sellerRfqFixtures,
  sendRfqCounter,
  splitCandidates,
  targetTotal,
  answerRfqQuestion,
  cancelRfq,
} from '@/api/rfq';

import { matchCatalogProduct, parseRfqCsv } from './wizard/csv-import';

const PF02 = 'ZO-2026-11-0018';
const rfqOf = (id: string) => findBuyerRfq(id)!;
const codeOf = (fn: () => unknown) => {
  try {
    fn();
  } catch (error) {
    return error instanceof ApiError ? error.code : String(error);
  }
  return null;
};

describe('buyer RFQ — PF-02 numbers', () => {
  beforeEach(() => resetAllFixtures());

  it('joins the seller fixtures: three bids, ChemPol counter open → NEGOTIATING', () => {
    const rfq = rfqOf(PF02);
    expect(rfq.bids.map((b) => b.sellerName)).toEqual(['ChemPol S.A.', 'PakSerwis sp. z o.o.', 'Folmax sp. z o.o.']);
    expect(rfq.status).toBe('NEGOTIATING');
    expect(rfq.counter?.sellerId).toBe(CHEMPOL_ID);
    expect(rfq.questions).toHaveLength(2);
    expect(findBuyerRfq('ZO/2026/11/0018')?.id).toBe(PF02);
  });

  it('best whole bid 13 160,00 zł (ChemPol) vs per-line award 12 980,00 zł', () => {
    const rfq = rfqOf(PF02);
    expect(targetTotal(rfq.lines)).toBe('12508.00');
    expect(bestWhole(rfq.lines, rfq.bids)).toEqual({ sellerId: CHEMPOL_ID, total: '13160.00' });
    const split = bestSplit(rfq.lines, rfq.bids)!;
    expect(split.total).toBe('12980.00');
    expect(split.assignment['0018-1']).toBe('seller-folmax');
    expect(new Set(Object.values(split.assignment))).toEqual(new Set(['seller-folmax', 'seller-pakserwis']));
    const summary = planSummary(rfq, effectivePlan(rfq));
    expect(summary.orders.map((o) => [o.sellerName, o.net, o.deliveryNet, o.gross])).toEqual([
      ['PakSerwis sp. z o.o.', '6080.00', '488.00', '7478.40'],
      ['Folmax sp. z o.o.', '6900.00', '260.00', '8487.00'],
    ]);
    expect([summary.net, summary.vat, summary.gross]).toEqual(['12980.00', '2985.40', '15965.40']);
    expect(deviationPct(summary.net, targetTotal(rfq.lines))).toBe(3.8);
  });

  it('deviation tones and scores follow the weights', () => {
    const rfq = rfqOf(PF02);
    expect(deviationPct('2.55', '2.40')).toBe(6.3);
    expect(deviationPct('16.60', '16.90')).toBe(-1.8);
    const scores = scoreBids(rfq.lines, rfq.bids, DEFAULT_WEIGHTS);
    expect(scores[CHEMPOL_ID]).toBeGreaterThan(scores['seller-folmax']!);
    const reliabilityOnly = scoreBids(rfq.lines, rfq.bids, { price: 0, leadTime: 0, completeness: 0, reliability: 1 });
    expect(reliabilityOnly).toEqual({ [CHEMPOL_ID]: 92, 'seller-pakserwis': 88, 'seller-folmax': 74 });
    expect(codeOf(() => patchRfqEvaluation({ rfqId: PF02, weights: { ...DEFAULT_WEIGHTS, completeness: 0.1 } }))).toBe('RFQ_WEIGHTS_SUM_INVALID');
  });

  it('the single counter round is already used on the seeded request', () => {
    expect(codeOf(() => sendRfqCounter({ rfqId: PF02, sellerId: 'seller-pakserwis', lines: [{ rfqLineId: '0018-1', price: '17.00' }], comment: '', hours: 48 }))).toBe('COUNTER_ROUND_USED');
  });

  it('award needs the descriptive line mapped, then creates 2 orders in the purchase store', () => {
    const rfq = rfqOf(PF02);
    const plan = effectivePlan(rfq);
    expect(codeOf(() => awardRfq({ rfqId: PF02, plan, mode: 'PerItem' }))).toBe('FREE_TEXT_UNMAPPED');
    const mapped = plan.map((p) => (p.rfqLineId === '0018-4' ? { ...p, mappedProductId: 'narozniki-ochronne-50' } : p));
    const { orders } = awardRfq({ rfqId: PF02, plan: mapped, mode: 'PerItem' });
    expect(orders.map((o) => [o.seller.name, o.totalGross, o.lines.length, o.riskReview])).toEqual([
      ['PakSerwis sp. z o.o.', '7478.40', 3, false],
      ['Folmax sp. z o.o.', '8487.00', 1, true],
    ]);
    expect(orders.every((o) => purchaseOrdersFixtures.find((x) => x.id === o.id))).toBe(true);
    expect(orders[0]!.lines.every((l) => l.priceSource === 'przetarg')).toBe(true);
    const awarded = rfqOf(PF02);
    expect(awarded.status).toBe('AWARDED');
    expect(awarded.award).toMatchObject({ totalNet: '12980.00', bestWholeNet: '13160.00', targetNet: '12508.00' });
    // Seller side: the request is awarded, ChemPol lost and its open counter is closed.
    expect(sellerRfqFixtures.find((r) => r.id === PF02)?.status).toBe('AWARDED');
    expect(sellerBidFixtures.find((b) => b.rfqId === PF02)?.status).toBe('REJECTED');
    expect(counterOfferFixtures.find((c) => c.rfqId === PF02)?.status).toBe('EXPIRED');
  });

  it('splits a line by quantity between sellers: add / remove a bid, Σ vs requested, I11 offered and MOQ', () => {
    const rfq = rfqOf(PF02);
    const LINE = '0018-1';
    const line = rfq.lines.find((l) => l.id === LINE)!;
    const base = effectivePlan(rfq);
    const winner = base.find((p) => p.rfqLineId === LINE)!;
    expect(awardPlanIssues(rfq, base)).toEqual([]);
    // the other bids quoting the line can take a part of it; the current winner is not offered twice
    const candidates = splitCandidates(rfq, base, LINE);
    expect(candidates.map((b) => b.sellerId)).not.toContain(winner.sellerId);
    const second = candidates[0]!;
    // the winner gives up 100 units: the added bid takes the rest (at most what it offers)
    const shortened = base.map((p) => (p === winner ? { ...p, quantity: winner.quantity - 100 } : p));
    const split = addSplitEntry(rfq, shortened, LINE, second.sellerId);
    expect(split.filter((p) => p.rfqLineId === LINE).map((p) => [p.sellerId, p.quantity])).toEqual([
      [winner.sellerId, winner.quantity - 100],
      [second.sellerId, 100],
    ]);
    expect(awardedByLine(split)[LINE]).toBe(line.quantity);
    expect(awardPlanIssues(rfq, split)).toEqual([]);
    expect(splitCandidates(rfq, split, LINE).map((b) => b.sellerId)).not.toContain(second.sellerId);
    expect(addSplitEntry(rfq, split, LINE, second.sellerId)).toEqual(split); // no duplicate (line, seller)

    // Σ above the requested quantity → AWARD_QTY_EXCEEDED for the line
    const over = split.map((p) =>
      p.rfqLineId === LINE && p.sellerId === second.sellerId ? { ...p, quantity: 101 } : p.rfqLineId === '0018-4' ? { ...p, mappedProductId: 'narozniki-ochronne-50' } : p,
    );
    expect(awardPlanIssues(rfq, over)).toContainEqual({ code: 'AWARD_QTY_EXCEEDED', rfqLineId: LINE, limit: line.quantity, quantity: line.quantity + 1 });
    expect(codeOf(() => awardRfq({ rfqId: PF02, plan: over, mode: 'PerItem' }))).toBe('AWARD_QTY_EXCEEDED');

    // below the offer MOQ (known from OfferUpserted.moq) → OFFER_QTY_RULE; an unknown MOQ is not checked
    const withMoq = { ...rfq, bids: rfq.bids.map((b) => (b.sellerId === second.sellerId ? { ...b, lines: b.lines.map((l) => (l.rfqLineId === LINE ? { ...l, moq: 120 } : l)) } : b)) };
    expect(awardPlanIssues(withMoq, split)).toEqual([{ code: 'OFFER_QTY_RULE', rfqLineId: LINE, sellerId: second.sellerId, limit: 120, quantity: 100 }]);
    expect(addSplitEntry(withMoq, shortened, LINE, second.sellerId).find((p) => p.sellerId === second.sellerId && p.rfqLineId === LINE)?.quantity).toBe(120);

    // remove the added bid → back to one seller on the line, 100 units open again
    const removed = removeSplitEntry(split, LINE, second.sellerId);
    expect(removed).toEqual(shortened);
    expect(awardedByLine(removed)[LINE]).toBe(line.quantity - 100);
    expect(awardPlanIssues(rfq, removed)).toEqual([]);
  });

  it('answers and cancellation reach the seller fixtures', () => {
    answerRfqQuestion(PF02, 'q-2', 'Tak, jako zamiennik.');
    expect(sellerRfqFixtures.find((r) => r.id === PF02)?.questions.find((q) => q.id === 'q-2')?.answer).toBe('Tak, jako zamiennik.');
    cancelRfq({ rfqId: PF02, reason: 'planChanged', message: '' });
    expect(rfqOf(PF02).status).toBe('CANCELLED');
    expect(sellerRfqFixtures.find((r) => r.id === PF02)?.status).toBe('CANCELLED');
    expect(sellerBidFixtures.find((b) => b.rfqId === PF02)?.status).toBe('REJECTED');
  });
});

describe('buyer RFQ — wizard to seller board to counter', () => {
  beforeEach(() => resetAllFixtures());

  it('a published request appears on the seller board with matched offers and simulated market bids', () => {
    const draft = saveRfqDraft(pf02RfqDraft());
    expect(draft.status).toBe('DRAFT');
    expect(sellerRfqFixtures.find((r) => r.id === draft.id)).toBeUndefined();
    const rfq = publishRfq(draft.id);
    expect(rfq.status).toBe('PUBLISHED');
    expect(rfq.bids.map((b) => b.sellerId)).toEqual(['seller-pakserwis', 'seller-folmax']);
    const shared = sellerRfqFixtures.find((r) => r.id === draft.id)!;
    expect(shared).toMatchObject({ buyerName: 'Hurtownia Bracia Nowak', scope: 'INVITATION', status: 'PUBLISHED', targetPriceVisible: false });
    expect(shared.lines.map((l) => [l.matchedOfferId, l.descriptive, l.targetPrice])).toEqual([
      ['off-fs-23-500', false, null],
      ['off-tp-48-66', false, null],
      ['off-kk-640', false, null],
      [null, true, null],
    ]);
    expect(listBuyerRfqs().some((r) => r.id === draft.id)).toBe(true);
  });

  it('rejects a deadline under 24 h', () => {
    const payload = pf02RfqDraft();
    const draft = saveRfqDraft({ ...payload, params: { ...payload.params, deadline: new Date(Date.now() + 3_600_000).toISOString() } });
    expect(codeOf(() => publishRfq(draft.id))).toBe('RFQ_DEADLINE_TOO_SOON');
  });

  it("the seller's bid shows in the comparison and the buyer's counter becomes the seller's counter", () => {
    const rfq = publishRfq(saveRfqDraft(pf02RfqDraft()).id);
    const [folia, tasma, karton, narozniki] = rfq.lines.map((l) => l.id) as [string, string, string, string];
    // ChemPol bids through the seller workspace (same store as SCR-219).
    sellerBidFixtures.upsert(
      {
        ...sellerBidFixtures.find((b) => b.id === 'bid-0018')!,
        id: 'bid-new',
        rfqId: rfq.id,
        status: 'SUBMITTED',
        counterId: null,
        lines: [
          { rfqLineId: folia, name: 'Folia', offerId: 'off-fs-23-500', unitPrice: '17.00', quantity: 400, leadTimeDays: 3 },
          { rfqLineId: tasma, name: 'Taśma', offerId: 'off-tp-48-66', unitPrice: '2.55', quantity: 720, leadTimeDays: 3 },
          { rfqLineId: karton, name: 'Karton', offerId: 'off-kk-640', unitPrice: '4.80', quantity: 600, leadTimeDays: 3 },
          { rfqLineId: narozniki, name: 'Narożniki kartonowe 50×50 mm', offerId: 'off-no-50', unitPrice: '0.42', quantity: 3000, leadTimeDays: 5 },
        ],
      },
      (b) => b.id,
    );
    expect(findBuyerRfq(rfq.id)!.bids.map((b) => b.sellerId)).toEqual([CHEMPOL_ID, 'seller-pakserwis', 'seller-folmax']);
    // Sealed until the deadline: no counter while PUBLISHED.
    const counter = { rfqId: rfq.id, sellerId: CHEMPOL_ID, lines: [{ rfqLineId: tasma, price: '2.40' }, { rfqLineId: karton, price: '4.70' }], comment: 'Prosimy o dopasowanie.', hours: 48 };
    expect(codeOf(() => sendRfqCounter(counter))).toBe('RFQ_INVALID_TRANSITION');
    closeRfqNow(rfq.id);
    expect(bestWhole(findBuyerRfq(rfq.id)!.lines, findBuyerRfq(rfq.id)!.bids)?.total).toBe('13160.00');
    const negotiating = sendRfqCounter(counter);
    expect(negotiating.status).toBe('NEGOTIATING');
    const sellerCounter = counterOfferFixtures.find((c) => c.rfqId === rfq.id)!;
    expect(sellerCounter).toMatchObject({ bidId: 'bid-new', status: 'OPEN', buyerName: 'Hurtownia Bracia Nowak' });
    expect(sellerCounter.lines.map((l) => [l.myPrice, l.buyerPrice, l.quantity])).toEqual([
      ['2.55', '2.40', 720],
      ['4.80', '4.70', 600],
    ]);
    expect(sellerBidFixtures.find((b) => b.id === 'bid-new')).toMatchObject({ status: 'COUNTERED', counterId: sellerCounter.id });
    expect(codeOf(() => sendRfqCounter(counter))).toBe('COUNTER_ROUND_USED');
  });
});

describe('CSV import of request lines', () => {
  it('matches catalog products, keeps unknown names as descriptive and flags missing quantities', async () => {
    const { masterProductsFixtures } = await import('@/api/catalog/offers-fixtures');
    const products = masterProductsFixtures.all();
    expect(matchCatalogProduct('Folia stretch 23mic 500mm', products)?.id).toBe('folia-stretch-23');
    expect(matchCatalogProduct('Narozniki 50x50', products)).toBeNull();
    const rows = parseRfqCsv('nazwa;ilosc;cena\nFolia stretch 23mic 500mm;400;16,90\nTasma pakowa brazowa 48mm;720;2,40\nNarozniki 50x50;3000;0,40\nFolia bąbelkowa 1m;?;', products);
    expect(rows.map((r) => r.status)).toEqual(['MATCHED', 'MATCHED', 'DESCRIPTIVE', 'NO_QUANTITY']);
    expect(rows[0]).toMatchObject({ quantity: 400, targetPrice: '16.90' });
    expect(rows[1]?.product?.id).toBe('tasma-pakowa-48');
  });
});
