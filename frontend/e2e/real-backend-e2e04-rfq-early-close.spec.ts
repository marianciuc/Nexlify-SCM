import { expect, test } from '@playwright/test';

import { api, apiOk, poll, realBackendOnly, session as apiLogin, ssoLogin, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-04 "early close of a tender" (flow 43, SCR-118) against the REAL backend. Opt-in:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e04-rfq-early-close.spec.ts
 *
 * The purchaser publishes a tender (deadline in 26 h) for Agro-Pol and Mega-Trade, Agro-Pol bids, then the purchaser
 * ends the bidding in the UI ("Zakończ zbieranie ofert", `POST /rfq/{id}/close`) long before the deadline:
 *   1. the tender is CLOSED with `closedAt` < deadline, the submitted bid is kept (SUBMITTED);
 *   2. offers stop being accepted: a new bid of Mega-Trade and the withdrawal of Agro-Pol → 409 RFQ_NOT_OPEN;
 *   3. the transition is guarded: a second close → 409 RFQ_INVALID_TRANSITION, a seller may not close (403);
 *   4. `RfqClosed{reason=BUYER}` → notification: Agro-Pol (bidder), Mega-Trade (invited) and the buyer get
 *      "Zapytanie <nr> zamknięte przed terminem" in their notification list;
 *   5. the closed tender opens the counter-offer round (needs CLOSED — the gap annotated in E2E-02).
 * The tender is cancelled at the end.
 */
realBackendOnly();

const AFTER_RELOAD = { timeout: 60_000 };
const BUYER = 'purchaser@baltyk.pl';
const SELLER_A = 'sales@agropol.pl';
const SELLER_B = 'sales@megatrade.pl';
const AGRO_POL = '00000000-0000-0000-0000-000000000020';
const MEGA_TRADE = '00000000-0000-0000-0000-000000000030';
const FILM = '20000000-0000-0000-0000-000000000001'; // Folia stretch 23 µm, 500 mm, 2,4 kg (both sellers)
// 40 szt.: the film offer MOQ is 40 — a smaller bid is rejected with 422 OFFER_QTY_RULE (vault 23 I5)

interface BuyerRfq {
  id: string;
  number: string;
  status: string;
  deadline: string;
  lines: { id: string }[];
  bids: { id: string; sellerId: string; status: string }[];
}
interface SellerRfq {
  id: string;
  status: string;
  lines: { id: string; matchedOfferId: string | null }[];
}
interface CatalogProduct {
  offers: { id: string; seller: { id: string } }[];
}
interface AppNotification {
  title: string;
  message: string;
  type: string;
  referenceId: string;
  href: string;
}

let rfqId: string | null = null;

test.afterAll(async ({ request }) => {
  test.setTimeout(60_000);
  if (!rfqId) return;
  const buyer = await apiLogin(request, BUYER);
  const rfq = await api<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
  if (rfq.status === 200 && ['DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING'].includes(rfq.body.status)) {
    await api(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/cancel`, { rfqId, reason: 'OTHER', message: 'E2E-04 cleanup' });
  }
});

async function offerOf(request: Parameters<typeof apiOk>[0], buyer: ApiSession, view: SellerRfq, sellerId: string): Promise<string> {
  const matched = view.lines[0]?.matchedOfferId;
  if (matched) return matched;
  const product = await apiOk<CatalogProduct>(request, buyer, 'GET', `/api/v1/catalog/master-products/${FILM}`);
  const offer = product.offers.find((o) => o.seller.id === sellerId);
  expect(offer, `offer of ${sellerId}`).toBeTruthy();
  return offer!.id;
}

test('E2E-04: buyer closes a tender before the deadline → no more bids, sellers notified', async ({ page, request }) => {
  test.setTimeout(300_000);
  const failures = track5xx(page);
  const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const title = `E2E-04 zamknięcie ${stamp}`;

  // 1. Purchaser drafts and publishes a tender with one catalog line for two invited sellers.
  const buyer = await apiLogin(request, BUYER);
  const deadline = new Date(Date.now() + 26 * 3600_000).toISOString();
  const draft = await apiOk<BuyerRfq>(request, buyer, 'POST', '/api/v1/rfq', {
    params: { title, deadline, currency: 'PLN', scope: 'INVITED', targetPriceVisible: false, partialQuantities: true, substitutesAllowed: false, awardPerLine: false, earlyAward: false },
    lines: [{ id: 'l1', name: '', source: 'CATALOG', masterProductId: FILM, quantity: 40, unit: 'szt.', targetPrice: '30.00' }],
    invitedSellerIds: [AGRO_POL, MEGA_TRADE],
  });
  rfqId = draft.id;
  const published = await apiOk<BuyerRfq>(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/publish`);
  expect(published.status).toBe('PUBLISHED');
  const lineId = published.lines[0]!.id;

  // 2. Agro-Pol bids while the tender is open.
  const validUntil = new Date(Date.now() + 10 * 86400_000).toISOString();
  const sellerA = await apiLogin(request, SELLER_A);
  const viewA = await apiOk<SellerRfq>(request, sellerA, 'GET', `/api/v1/rfq/${rfqId}`);
  const bidA = await apiOk<{ id: string; status: string }>(request, sellerA, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    submit: true,
    lines: [{ rfqLineId: lineId, offerId: await offerOf(request, buyer, viewA, AGRO_POL), unitPrice: '29.40', quantity: 40, leadTimeDays: 2, skipped: false }],
  });
  expect(bidA.status).toBe('SUBMITTED');

  // 3. The purchaser ends the bidding in the UI (SCR-118).
  await ssoLogin(page, BUYER);
  await page.goto(`/buyer/requests/${rfqId}`);
  await expect(page.getByText('Zapytanie opublikowane').first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText('Zamknięcie przed terminem')).toBeVisible();
  const closeCall = page.waitForResponse((r) => r.url().endsWith(`/api/v1/rfq/${rfqId}/close`) && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Zakończ zbieranie ofert' }).click();
  expect((await closeCall).status(), 'POST /rfq/{id}/close').toBe(200);
  await expect(page.getByText('Zapytanie zamknięte').first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByRole('button', { name: 'Zakończ zbieranie ofert' })).toHaveCount(0);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e04-rfq-closed-early.png', fullPage: true });

  // Checkpoint 1: CLOSED before the deadline, the bid is kept.
  const closed = await apiOk<BuyerRfq>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}`);
  expect(closed.status).toBe('CLOSED');
  expect(new Date(closed.deadline).getTime(), 'deadline still ahead: closed early').toBeGreaterThan(Date.now() + 20 * 3600_000);
  expect(closed.bids.map((b) => [b.sellerId, b.status])).toEqual([[AGRO_POL, 'SUBMITTED']]);

  // Checkpoint 2: offers are no longer accepted.
  const sellerB = await apiLogin(request, SELLER_B);
  const viewB = await apiOk<SellerRfq>(request, sellerB, 'GET', `/api/v1/rfq/${rfqId}`);
  expect(viewB.status, 'seller projection').toBe('CLOSED');
  const lateBid = await api<{ code: string }>(request, sellerB, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    submit: true,
    lines: [{ rfqLineId: lineId, offerId: await offerOf(request, buyer, viewB, MEGA_TRADE), unitPrice: '28.90', quantity: 36, leadTimeDays: 3, skipped: false }],
  });
  expect(lateBid.status, `late bid: ${lateBid.text}`).toBe(409);
  expect(lateBid.body.code).toBe('RFQ_NOT_OPEN');
  const withdraw = await api<{ code: string }>(request, sellerA, 'POST', `/api/v1/rfq/bids/${bidA.id}/withdraw`);
  expect(withdraw.status, `withdraw after close: ${withdraw.text}`).toBe(409);
  expect(withdraw.body.code).toBe('RFQ_NOT_OPEN');

  // Checkpoint 3: transition guards.
  const again = await api<{ code: string }>(request, await apiLogin(request, BUYER), 'POST', `/api/v1/rfq/${rfqId}/close`);
  expect(again.status).toBe(409);
  expect(again.body.code).toBe('RFQ_INVALID_TRANSITION');
  expect((await api(request, sellerB, 'POST', `/api/v1/rfq/${rfqId}/close`)).status, 'a seller cannot close').toBe(403);

  // Checkpoint 4: RfqClosed{reason=BUYER} → notification for the bidder, the invited seller and the buyer.
  const expectedTitle = `Zapytanie ${closed.number} zamknięte przed terminem`;
  for (const email of [SELLER_A, SELLER_B, BUYER]) {
    const note = await poll(
      async () => {
        const r = await api<{ content: AppNotification[] }>(request, await apiLogin(request, email), 'GET', '/api/v1/notifications?page=0&size=50');
        return r.status === 200 ? r.body.content.find((n) => n.title === expectedTitle) : null;
      },
      `notification "${expectedTitle}" for ${email}`,
      60_000
    );
    expect(note.type).toBe('RFQ');
    expect(note.referenceId).toBe(closed.number);
    expect(note.href).toContain(rfqId);
    if (email !== BUYER) expect(note.message).toContain('Nowe oferty nie są przyjmowane');
  }

  // Checkpoint 5: the closed tender opens the counter-offer round (POST /counters requires CLOSED).
  const negotiating = await apiOk<BuyerRfq>(request, await apiLogin(request, BUYER), 'POST', `/api/v1/rfq/${rfqId}/counters`, {
    rfqId,
    sellerId: AGRO_POL,
    lines: [{ rfqLineId: lineId, price: '28.50' }],
    comment: 'E2E-04: prosimy o lepszą cenę',
    hours: 24,
  });
  expect(negotiating.status).toBe('NEGOTIATING');

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
