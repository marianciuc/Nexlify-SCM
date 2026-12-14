import { expect, test, type APIRequestContext } from '@playwright/test';

import {
  AFTER_RELOAD,
  api,
  apiOk,
  cancelOrders,
  ensureStock,
  gotoSettled,
  poll,
  realBackendOnly,
  retryWhileAtUnpaidLimit,
  session,
  ssoLogin,
  track5xx,
} from './real-backend-helpers';

/**
 * E2E-22 "Deferred payment (simulated financing partner)" (WS-8) against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e22-financing.spec.ts
 *
 *   1. offer + agreement (30 days): ACTIVE, fee 2.50 %, the seller sees a FINANCING payout;
 *   2. security: `repay` only starts a payment (the agreement stays ACTIVE); another company gets 404;
 *   3. the overdue job (time shifted +31 d) marks it OVERDUE and a new offer is refused (OVERDUE_AGREEMENT);
 *   4. repayment is confirmed through the stand's simulation endpoint → REPAID; the buyer UI shows it.
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';
const FOREIGN = 'admin@megatrade.pl';
const SELLER_FINANCE = 'finance@agropol.pl';
const SELLER_WAREHOUSE = 'warehouse@agropol.pl';
const PLATFORM_FINANCE = 'finance@nexlify.pl';
const OFFER = '30000000-0000-0000-0000-000000000007';
const LOCATION = '20000000-0000-0000-0000-000000001008';
const SCREENS = '../docs/superpowers/w2-screens';

interface Invoice { id: string; number: string; kind: string; gross: string; paid: string }
interface Order { id: string; number: string; status: string; invoices: Invoice[] }
interface Agreement { id: string; orderId: string; status: string; amount: string; feePct: string; feeAmount: string; sellerPayout: string; termDays: number }
interface Offer { eligible: boolean; reason: string | null }

const created: string[] = [];
test.afterAll(async ({ request }) => {
  await cancelOrders(request, BUYER, created).catch(() => undefined);
});

async function placeOrder(request: APIRequestContext, label: string): Promise<Order> {
  const buyer = await session(request, BUYER);
  const lines = [{ offerId: OFFER, quantity: 10 }];
  const quote = await apiOk<{ quotes: { quoteId: string; sellerId: string; defaultWindowId: string }[] }>(request, buyer, 'POST', '/api/v1/checkout/quote', { lines, locationId: LOCATION });
  const q = quote.quotes[0]!;
  const res = await retryWhileAtUnpaidLimit(`checkout of ${label}`, async () => {
    const r = await api(request, buyer, 'POST', '/api/v1/checkout', {
      locationId: LOCATION, lines, windows: { [q.sellerId]: q.defaultWindowId }, quoteIds: [q.quoteId], acceptChangedQuote: true,
    });
    return { status: r.status, body: r.text };
  });
  expect(res.status, res.body).toBeLessThan(300);
  const placed = (JSON.parse(res.body) as { orders: { id: string; number: string }[] }).orders[0]!;
  created.push(placed.id);
  return poll(async () => {
    const o = await apiOk<Order>(request, await session(request, BUYER), 'GET', `/api/v1/orders/${placed.id}`);
    return o.status === 'AWAITING_PAYMENT' && o.invoices.length >= 2 ? o : null;
  }, `${placed.number} invoiced`, 120_000);
}

test('E2E-22: deferred payment lifecycle, repayment only through the provider confirmation', async ({ page, request }) => {
  test.setTimeout(600_000);
  const failures = track5xx(page);
  await ensureStock(request, SELLER_WAREHOUSE, { productName: 'Rękawice nitrylowe M, 100 szt.', warehouseCode: 'WAW1', minAvailable: 50, unitPrice: '15.20', spec: 'E2E-22' });

  // Any leftover overdue agreement from an aborted run would block the buyer: repay what is open first.
  const buyerSession = await session(request, BUYER);
  for (const a of await apiOk<Agreement[]>(request, buyerSession, 'GET', '/api/v1/billing/financing/agreements?role=buyer')) {
    if (a.status !== 'REPAID') await api(request, buyerSession, 'POST', `/api/v1/billing/financing/agreements/${a.id}/repay/simulate`);
  }

  // --- 1. offer + agreement ----------------------------------------------------------------------------------
  const order = await placeOrder(request, 'E2E-22');
  const offer = await apiOk<Offer>(request, await session(request, BUYER), 'GET', `/api/v1/billing/financing/offer?orderId=${order.id}`);
  expect(offer.eligible, offer.reason ?? '').toBe(true);
  const agreement = await apiOk<Agreement>(request, await session(request, BUYER), 'POST', '/api/v1/billing/financing/agreements',
    { orderId: order.id, termDays: '30' }, { 'Idempotency-Key': `e22-${order.id}` });
  expect(agreement.status).toBe('ACTIVE');
  expect(agreement.termDays).toBe(30);
  expect(Number(agreement.feePct)).toBeCloseTo(2.5, 2);
  expect(Math.round(Number(agreement.feeAmount) * 100)).toBe(Math.round((Number(agreement.amount) * 100 * 2.5) / 100));

  const payoutRow = await poll(async () => {
    const fin = await apiOk<{ payouts: { source: string; orderNumber?: string; status: string }[] }>(request, await session(request, SELLER_FINANCE), 'GET', '/api/v1/billing/seller/finance');
    return fin.payouts.find((p) => p.orderNumber === order.number && p.source === 'FINANCING') ?? null;
  }, 'FINANCING payout row of the seller', 90_000);
  expect(payoutRow.source).toBe('FINANCING');

  // --- 2. security: repay does not mark the agreement repaid; foreign company is refused -------------------------
  const started = await apiOk<Agreement>(request, await session(request, BUYER), 'POST', `/api/v1/billing/financing/agreements/${agreement.id}/repay`);
  expect(started.status).toBe('ACTIVE');
  const foreign = await api<{ code: string }>(request, await session(request, FOREIGN), 'POST', `/api/v1/billing/financing/agreements/${agreement.id}/repay`);
  expect([foreign.status, foreign.body.code]).toEqual([404, 'FINANCING_AGREEMENT_NOT_FOUND']);
  const foreignSim = await api<{ code: string }>(request, await session(request, FOREIGN), 'POST', `/api/v1/billing/financing/agreements/${agreement.id}/repay/simulate`);
  expect(foreignSim.status).toBe(404);

  // --- 3. overdue job ------------------------------------------------------------------------------------------
  const asOf = new Date(Date.now() + 31 * 86_400_000).toISOString();
  await apiOk(request, await session(request, PLATFORM_FINANCE), 'POST', `/api/v1/billing/financing/jobs/overdue?asOf=${encodeURIComponent(asOf)}`);
  const overdue = await poll(async () => {
    const list = await apiOk<Agreement[]>(request, await session(request, BUYER), 'GET', '/api/v1/billing/financing/agreements?role=buyer');
    return list.find((a) => a.id === agreement.id && a.status === 'OVERDUE') ?? null;
  }, 'agreement OVERDUE', 60_000);
  expect(overdue.status).toBe('OVERDUE');
  const second = await placeOrder(request, 'E2E-22 second');
  const refused = await apiOk<Offer>(request, await session(request, BUYER), 'GET', `/api/v1/billing/financing/offer?orderId=${second.id}`);
  expect([refused.eligible, refused.reason]).toEqual([false, 'OVERDUE_AGREEMENT']);

  // --- 4. buyer UI + repayment confirmed through the stand simulation ---------------------------------------------------
  await ssoLogin(page, 'finance@baltyk.pl');
  await gotoSettled(page, '/buyer/finance');
  await expect(page.getByTestId(`deferred-status-${agreement.id}`).first()).toBeVisible(AFTER_RELOAD);
  await page.screenshot({ path: `${SCREENS}/ws8-e22-01-buyer-overdue.png`, fullPage: true });
  const repaid = await apiOk<Agreement>(request, await session(request, BUYER), 'POST', `/api/v1/billing/financing/agreements/${agreement.id}/repay/simulate`);
  expect(repaid.status).toBe('REPAID');
  await gotoSettled(page, '/buyer/finance');
  await expect(page.getByTestId(`deferred-status-${agreement.id}`).first()).toContainText(/Spłacon|REPAID/i, AFTER_RELOAD);
  await page.screenshot({ path: `${SCREENS}/ws8-e22-02-buyer-repaid.png`, fullPage: true });

  expect(failures, '5xx responses').toEqual([]);
});
