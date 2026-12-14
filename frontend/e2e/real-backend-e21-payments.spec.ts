import { expect, test } from '@playwright/test';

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
 * E2E-21 "Stripe Connect payments" (WS-8) against the REAL backend (billing's FAKE gateway plays Stripe on the stand):
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e21-payments.spec.ts
 *
 *   1. the seller (Agro-Pol) connects its payments account on /supplier/payments (onboarding + simulated completion) → ACTIVE;
 *   2. the buyer places an order and pays by card; the seller finance shows a real STRIPE_TRANSFER payout row (PAID),
 *      amount = goods - commission, not the weekly forecast;
 *   3. the seller cancels the paid order → refund → the transfer is reversed (payout row drops to 0.00);
 *   4. subscription: a plan upgrade is paid through the checkout; plan and modules change only after the payment
 *      is confirmed (simulated success); the company is restored afterwards.
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';
const SUBSCRIBER = 'admin@pomorzebud.pl'; // 3 users: fits the MAGAZYN plan, so the downgrade guard does not block
const SELLER_SALES = 'sales@agropol.pl';
const SELLER_FINANCE = 'finance@agropol.pl';
const SELLER_WAREHOUSE = 'warehouse@agropol.pl';
const OFFER = '30000000-0000-0000-0000-000000000007';
const LOCATION = '20000000-0000-0000-0000-000000001008';
const SCREENS = '../docs/superpowers/w2-screens';

interface Invoice { id: string; number: string; kind: string; gross: string; paid: string }
interface Order { id: string; number: string; status: string; invoices: Invoice[] }
interface Payout { id: string; amount: string; status: string; source: string; orderNumber?: string }
interface AccountStatus { status: string; simulation: boolean; transfersEnabled: boolean }

const created: string[] = [];

test.afterAll(async ({ request }) => {
  await cancelOrders(request, BUYER, created).catch(() => undefined);
});

test('E2E-21: Connect onboarding, paid order → real payout row, refund reverses it', async ({ page, request }) => {
  test.setTimeout(600_000);
  const failures = track5xx(page);

  // --- 1. seller onboarding through the UI ---------------------------------------------------------------------
  await ssoLogin(page, SELLER_FINANCE);
  await gotoSettled(page, '/supplier/payments');
  await expect(page.getByTestId('payments-account-status')).toBeVisible(AFTER_RELOAD);
  if ((await page.getByTestId('payments-account-status').getAttribute('data-status')) !== 'ACTIVE') {
    await page.getByTestId('payments-onboarding').click();
    await page.getByTestId('payments-simulate').click();
  }
  await expect(page.getByTestId('payments-account-status')).toHaveAttribute('data-status', 'ACTIVE', AFTER_RELOAD);
  await page.screenshot({ path: `${SCREENS}/ws8-e21-01-account-active.png`, fullPage: true });
  const admin = await session(request, SELLER_FINANCE);
  const account = await apiOk<AccountStatus>(request, admin, 'GET', '/api/v1/billing/seller/payments/account');
  expect(account.status).toBe('ACTIVE');
  expect(account.transfersEnabled).toBe(true);

  // --- 2. buyer places and pays an order -------------------------------------------------------------------------
  await ensureStock(request, SELLER_WAREHOUSE, { productName: 'Rękawice nitrylowe M, 100 szt.', warehouseCode: 'WAW1', minAvailable: 50, unitPrice: '15.20', spec: 'E2E-21' });
  const buyer = await session(request, BUYER);
  const lines = [{ offerId: OFFER, quantity: 10 }];
  const quote = await apiOk<{ quotes: { quoteId: string; sellerId: string; defaultWindowId: string }[] }>(request, buyer, 'POST', '/api/v1/checkout/quote', { lines, locationId: LOCATION });
  const q = quote.quotes[0]!;
  const placedRes = await retryWhileAtUnpaidLimit('checkout of E2E-21', async () => {
    const r = await api(request, buyer, 'POST', '/api/v1/checkout', {
      locationId: LOCATION, lines, windows: { [q.sellerId]: q.defaultWindowId }, quoteIds: [q.quoteId], acceptChangedQuote: true,
    });
    return { status: r.status, body: r.text };
  });
  expect(placedRes.status, placedRes.body).toBeLessThan(300);
  const placed = (JSON.parse(placedRes.body) as { orders: { id: string; number: string }[] }).orders[0]!;
  created.push(placed.id);
  const invoiced = await poll(async () => {
    const o = await apiOk<Order>(request, await session(request, BUYER), 'GET', `/api/v1/orders/${placed.id}`);
    return o.status === 'AWAITING_PAYMENT' && o.invoices.length >= 2 ? o : null;
  }, `${placed.number} invoiced`, 120_000);
  const balanceCents = invoiced.invoices.reduce((s, i) => s + Math.round(Number(i.gross) * 100) - Math.round(Number(i.paid) * 100), 0);
  const payment = await apiOk<{ id: string }>(request, await session(request, BUYER), 'POST', `/api/v1/orders/${placed.id}/payments`,
    { orderId: placed.id, amount: (balanceCents / 100).toFixed(2), method: 'card' }, { 'Idempotency-Key': `e21-${placed.id}` });
  await apiOk(request, await session(request, BUYER), 'POST', `/api/v1/payments/${payment.id}/simulate`, { outcome: 'success', cardLast4: '4242' });
  await poll(async () => {
    const o = await apiOk<Order>(request, await session(request, BUYER), 'GET', `/api/v1/orders/${placed.id}`);
    return o.status === 'IN_PROCESSING' ? o : null;
  }, `${placed.number} IN_PROCESSING`, 120_000);

  // --- 3. the seller sees a real transfer, not a forecast ---------------------------------------------------------
  const payoutOf = async (): Promise<Payout | undefined> => {
    const fin = await apiOk<{ payouts: Payout[] }>(request, await session(request, SELLER_FINANCE), 'GET', '/api/v1/billing/seller/finance');
    return fin.payouts.find((p) => p.orderNumber === placed.number && p.source === 'STRIPE_TRANSFER');
  };
  const transfer = await poll(async () => {
    const p = await payoutOf();
    return p && p.status === 'PAID' ? p : null;
  }, 'STRIPE_TRANSFER payout row PAID', 90_000);
  expect(Number(transfer.amount)).toBeGreaterThan(0);
  await gotoSettled(page, '/supplier/finance');
  await page.getByRole('tab', { name: 'Wypłaty' }).click();
  await expect(page.getByTestId('payout-source').first()).toBeVisible(AFTER_RELOAD);
  await page.screenshot({ path: `${SCREENS}/ws8-e21-02-seller-payout.png`, fullPage: true });

  // --- 4. the seller cancels the paid order: refund + transfer reversal ------------------------------------------------
  const sales = await session(request, SELLER_SALES);
  const cancel = await api(request, sales, 'POST', `/api/v1/orders/${placed.id}/cancel`, { reason: 'other', message: 'E2E-21 refund', actor: 'SELLER' });
  expect(cancel.status, cancel.text).toBeLessThan(300);
  await poll(async () => {
    const p = await payoutOf();
    return !p || Number(p.amount) === 0 ? true : null;
  }, 'payout reversed after the refund', 120_000);

  expect(failures, '5xx responses').toEqual([]);
});

test('E2E-21: a plan upgrade becomes active only after the payment is confirmed', async ({ request }) => {
  test.setTimeout(300_000);
  const admin = await session(request, SUBSCRIBER);
  interface Sub { plan: string; modules: string[] }
  const before = await apiOk<Sub>(request, admin, 'GET', '/api/v1/companies/me/subscription');
  try {
    const down = await api(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN', modules: [] });
    expect(down.status, down.text).toBeLessThan(300);
    const checkout = await apiOk<{ checkoutId: string; simulation: boolean }>(request, admin, 'POST', '/api/v1/companies/me/subscription/checkout', { plan: 'MAGAZYN_PRO', modules: [] });
    expect(checkout.simulation).toBe(true);
    // not paid yet: the plan is still the lower one
    expect((await apiOk<Sub>(request, admin, 'GET', '/api/v1/companies/me/subscription')).plan).toBe('MAGAZYN');
    await apiOk(request, admin, 'POST', `/api/v1/billing/subscription/checkouts/${checkout.checkoutId}/simulate`, { outcome: 'success' });
    await poll(async () => ((await apiOk<Sub>(request, admin, 'GET', '/api/v1/companies/me/subscription')).plan === 'MAGAZYN_PRO' ? true : null), 'plan MAGAZYN_PRO after the confirmed payment', 90_000);
  } finally {
    await api(request, await session(request, SUBSCRIBER), 'PUT', '/api/v1/companies/me/subscription', { plan: before.plan, modules: before.modules });
  }
});
