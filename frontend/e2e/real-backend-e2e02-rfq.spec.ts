import { expect, test, type Page } from '@playwright/test';

import { api, apiLogin, apiOk, cancelOrders, PASSWORD, poll, realBackendOnly, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-02 "tender → order" (vault note 16 §3, flow 43) against the REAL backend. Opt-in:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e02-rfq.spec.ts
 *
 * Purchaser (Hurtownia Bałtyk) drafts a tender with two catalog lines (L1 stretch film, L2 packing tape — both offered
 * by Agro-Pol and Mega-Trade) and a free-text line L3 (nitrile gloves), allows early award and publishes it. Agro-Pol
 * bids on all three lines (L3 with a substitute offer), Mega-Trade only on L1 and cheaper. The buyer checks the
 * comparison (bids carry the platform delivery quota → landed cost) in the UI, awards everything to Agro-Pol with L3
 * mapped to the master product of the substitute, and gets one order with `source = RFQ`; the losing bid is REJECTED.
 *
 * `source = RFQ`: orders stores it (`RfqAwardService` → `orders.source`) and publishes it in `OrderSubmitted`, but no read
 * API returns it (buyer/seller order views, analytics) — the spec proves it with what is exposed and set only on that
 * path: every line carries `priceSource = "przetarg"`, the award reports the real order id (ORDER_CREATED), and the
 * order is linked to the tender's result page.
 *
 * Not covered here: the counter-offer round. `POST /rfq/{id}/counters` requires status CLOSED, reached at the deadline
 * (RfqLifecycleJob) or by the buyer's early close `POST /rfq/{id}/close` — covered by E2E-04
 * (`real-backend-e2e04-rfq-early-close.spec.ts`), which closes early and opens the round. The created order is
 * cancelled at the end.
 */
realBackendOnly();

/** First paint after a full reload (session restore + data); generous because the dev machine runs the whole stack. */
const AFTER_RELOAD = { timeout: 60_000 };

const BUYER = 'purchaser@baltyk.pl';
const SELLER_A = 'sales@agropol.pl';
const SELLER_B = 'sales@megatrade.pl';
const AGRO_POL = '00000000-0000-0000-0000-000000000020';
const MEGA_TRADE = '00000000-0000-0000-0000-000000000030';
const FILM = '20000000-0000-0000-0000-000000000001'; // Folia stretch 23 µm, 500 mm, 2,4 kg (both sellers)
const TAPE = '20000000-0000-0000-0000-000000000002'; // Taśma pakowa 48 mm × 66 m, brązowa (both sellers)
const GLOVES = '20000000-0000-0000-0000-000000000005'; // Rękawice nitrylowe M (Agro-Pol) — substitute for L3

interface RfqLine {
  id: string;
  name: string;
  source: string;
  masterProductId: string | null;
  quantity: number | string;
}
interface BuyerBid {
  id: string;
  sellerId: string;
  status: string;
  lines: { rfqLineId: string; unitPrice: string; quantity: number | string; substitute: { offerId: string } | null }[];
  delivery: { total: string; perLine: Record<string, string> } | null;
}
interface BuyerRfq {
  id: string;
  number: string;
  status: string;
  title: string;
  lines: RfqLine[];
  bids: BuyerBid[];
  award: { orderIds: string[]; totalNet: string } | null;
}
interface SellerRfq {
  id: string;
  lines: { id: string; name: string; descriptive: boolean; matchedOfferId: string | null }[];
}
interface PurchaseOrder {
  id: string;
  number: string;
  status: string;
  source?: string;
  rfq?: { id?: string; number?: string } | null;
}
interface PurchaseOrderLine {
  masterProductId: string;
  quantity: number;
  unitPrice: string;
  priceSource: string;
}
interface CatalogProduct {
  id: string;
  offers: { id: string; seller: { id: string } }[];
}

const createdOrders: string[] = [];
let rfqId: string | null = null;

test.afterAll(async ({ request }) => {
  test.setTimeout(120_000);
  await cancelOrders(request, BUYER, createdOrders);
  // A failed run must not leave an open tender on the sellers' boards.
  if (rfqId) {
    const buyer = await apiLogin(request, BUYER);
    const rfq = await api<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
    if (rfq.status === 200 && ['DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING'].includes(rfq.body.status)) {
      await api(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/cancel`, { rfqId, reason: 'OTHER', message: 'E2E-02 cleanup' });
    }
  }
});

/**
 * SSO sign-in that tolerates a loaded dev machine: the login screen gives Keycloak 4 s to answer its discovery
 * document and otherwise shows "Spróbuj ponownie"; the code exchange after the Keycloak form can take > 30 s.
 */
async function ssoLoginPatient(page: Page, email: string): Promise<void> {
  await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
  await page.goto('/auth/login');
  const retry = page.getByRole('button', { name: 'Spróbuj ponownie' });
  // Poll the URL rather than wait for a navigation: the Keycloak page may already be (slowly) loading.
  await expect
    .poll(
      async () => {
        if (/\/realms\/nexlify\//.test(page.url())) return true;
        if (await retry.isVisible().catch(() => false)) await retry.click({ timeout: 2_000 }).catch(() => undefined);
        return false;
      },
      { timeout: 90_000, intervals: [1_000, 2_000, 4_000] }
    )
    .toBe(true);
  await page.locator('#username').waitFor({ timeout: 60_000 });
  await page.fill('#username', email);
  await page.fill('#password', PASSWORD);
  await Promise.all([page.waitForURL(/localhost:3000\/(?!auth)/, { timeout: 90_000, waitUntil: 'commit' }), page.click('#kc-login')]);
}

/** Agro-Pol's offer for a master product (buyer catalog, `GET /catalog/master-products/{id}`). */
async function offerOf(request: Parameters<typeof apiOk>[0], buyer: ApiSession, productId: string, sellerId: string): Promise<string> {
  const product = await apiOk<CatalogProduct>(request, buyer, 'GET', `/api/v1/catalog/master-products/${productId}`);
  const offer = product.offers.find((o) => o.seller.id === sellerId);
  expect(offer, `offer of ${sellerId} for ${productId}`).toBeTruthy();
  return offer!.id;
}

test('E2E-02: tender with a free-text line → bids → comparison → award → order (source RFQ)', async ({ page, request }) => {
  test.setTimeout(420_000);
  const failures = track5xx(page);
  const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const title = `E2E-02 przetarg ${stamp}`;

  // 1. Purchaser drafts and publishes (API: the wizard has 5 steps; the published tender is checked in the UI below).
  let buyer = await apiLogin(request, BUYER);
  const deadline = new Date(Date.now() + 26 * 3600_000).toISOString();
  const draft = await apiOk<BuyerRfq>(request, buyer, 'POST', '/api/v1/rfq', {
    params: { title, deadline, currency: 'PLN', scope: 'INVITED', targetPriceVisible: false, partialQuantities: true, substitutesAllowed: true, awardPerLine: true, earlyAward: true },
    lines: [
      { id: 'l1', name: '', source: 'CATALOG', masterProductId: FILM, quantity: 40, unit: 'szt.', targetPrice: '30.00' },
      { id: 'l2', name: '', source: 'CATALOG', masterProductId: TAPE, quantity: 100, unit: 'szt.', targetPrice: '5.00' },
      { id: 'l3', name: 'Rękawice nitrylowe jednorazowe, rozmiar M, op. 100 szt.', source: 'DESCRIPTIVE', masterProductId: null, quantity: 10, unit: 'op.', targetPrice: '25.00', specification: 'bezpudrowe, EN 455' },
    ],
    invitedSellerIds: [AGRO_POL, MEGA_TRADE],
  });
  rfqId = draft.id;
  expect(draft.status).toBe('DRAFT');
  expect(draft.lines).toHaveLength(3);
  const [l1, l2, l3] = draft.lines as [RfqLine, RfqLine, RfqLine];
  expect(l3.source).toBe('DESCRIPTIVE');
  const published = await apiOk<BuyerRfq>(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/publish`);
  expect(published.status).toBe('PUBLISHED');

  // 2. Both sellers see the tender on their board and bid (API).
  const validUntil = new Date(Date.now() + 10 * 86400_000).toISOString();
  const sellerA = await apiLogin(request, SELLER_A);
  const sellerViewA = await apiOk<SellerRfq>(request, sellerA, 'GET', `/api/v1/rfq/${rfqId}`);
  expect(sellerViewA.lines).toHaveLength(3);
  const offerOfLine = (view: SellerRfq, lineId: string) => view.lines.find((l) => l.id === lineId)?.matchedOfferId ?? null;
  const filmA = offerOfLine(sellerViewA, l1.id) ?? (await offerOf(request, buyer, FILM, AGRO_POL));
  const tapeA = offerOfLine(sellerViewA, l2.id) ?? (await offerOf(request, buyer, TAPE, AGRO_POL));
  const glovesA = await offerOf(request, buyer, GLOVES, AGRO_POL);
  const bidA = await apiOk<{ id: string; status: string; delivery: { total: string } | null }>(request, sellerA, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    notes: 'E2E-02',
    submit: true,
    lines: [
      { rfqLineId: l1.id, offerId: filmA, unitPrice: '29.40', quantity: 40, leadTimeDays: 2, skipped: false },
      { rfqLineId: l2.id, offerId: tapeA, unitPrice: '5.20', quantity: 100, leadTimeDays: 2, skipped: false },
      {
        rfqLineId: l3.id,
        offerId: null,
        unitPrice: '24.90',
        quantity: 10,
        leadTimeDays: 2,
        skipped: false,
        substitute: { offerId: glovesA, name: 'Rękawice nitrylowe M, 100 szt.', sku: '', reason: 'Odpowiednik z katalogu (EN 455)', unitPrice: '24.90' },
      },
    ],
  });
  expect(bidA.status).toBe('SUBMITTED');
  expect(Number(bidA.delivery?.total ?? 0), 'platform delivery quota of bid A').toBeGreaterThan(0);

  const sellerB = await apiLogin(request, SELLER_B);
  // the open board (PUBLISHED, deadline ahead): `/seller` lists every past tender by deadline, so a fresh one falls
  // off its first page once the stand has accumulated > 50 tenders
  const board = await apiOk<{ content: { id: string }[] }>(request, sellerB, 'GET', '/api/v1/rfq/board/open?page=0&size=200');
  expect(board.content.map((r) => r.id), 'tender on Mega-Trade board').toContain(rfqId);
  const sellerViewB = await apiOk<SellerRfq>(request, sellerB, 'GET', `/api/v1/rfq/${rfqId}`);
  const filmB = offerOfLine(sellerViewB, l1.id) ?? (await offerOf(request, buyer, FILM, MEGA_TRADE));
  const bidB = await apiOk<{ status: string }>(request, sellerB, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    submit: true,
    lines: [
      // 36 of 40 (partial): Mega-Trade's film offer is sold in multiples of 6 (vault 23 I5 → 422 OFFER_QTY_RULE)
      { rfqLineId: l1.id, offerId: filmB, unitPrice: '28.90', quantity: 36, leadTimeDays: 4, skipped: false },
      { rfqLineId: l2.id, skipped: true, quantity: 0 },
      { rfqLineId: l3.id, skipped: true, quantity: 0 },
    ],
  });
  expect(bidB.status).toBe('SUBMITTED');

  // 3. Comparison: both bids with their delivery quota (landed = goods + quota share).
  const withBids = await apiOk<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
  expect(withBids.bids.map((b) => b.sellerId).sort()).toEqual([AGRO_POL, MEGA_TRADE].sort());
  for (const bid of withBids.bids) expect(Number(bid.delivery?.total ?? 0), `delivery quota of ${bid.sellerId}`).toBeGreaterThan(0);

  await ssoLoginPatient(page, BUYER);
  await page.goto('/buyer/requests');
  await expect(page.getByText(title).first()).toBeVisible(AFTER_RELOAD);
  await page.goto(`/buyer/requests/${rfqId}/compare`);
  await expect(page.getByText(/Agro-Pol/).first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(/Mega-Trade/).first()).toBeVisible();
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e02-compare.png', fullPage: true });

  test.info().annotations.push({
    type: 'not covered',
    description: 'counter-offer round: needs status CLOSED (deadline or early close) — see E2E-04 (POST /rfq/{id}/close → counter → NEGOTIATING)',
  });

  // Opaque access tokens live ≤ 300 s and the UI steps above can take minutes on a loaded machine: sign in again.
  buyer = await apiLogin(request, BUYER);

  // 4. Award everything to Agro-Pol (early award: every line has an offer); L3 mapped to the gloves master product.
  const award = await apiOk<{ rfq: BuyerRfq; orders: PurchaseOrder[] }>(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/award`, {
    rfqId,
    mode: 'Total',
    plan: [
      { rfqLineId: l1.id, sellerId: AGRO_POL, quantity: 40, mappedProductId: null },
      { rfqLineId: l2.id, sellerId: AGRO_POL, quantity: 100, mappedProductId: null },
      { rfqLineId: l3.id, sellerId: AGRO_POL, quantity: 10, mappedProductId: GLOVES },
    ],
  });
  expect(award.rfq.status).toBe('AWARDED');
  expect(award.rfq.award?.orderIds ?? [], 'one award → one order').toHaveLength(1);
  const after = await apiOk<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
  const statusOf = (seller: string) => after.bids.find((b) => b.sellerId === seller)?.status;
  expect(statusOf(AGRO_POL)).toBe('ACCEPTED');
  expect(statusOf(MEGA_TRADE)).toBe('REJECTED');

  // 5. orders consumes RfqAwarded → Order(source = RFQ) → saga; the award reports the created order.
  const orders = await poll(
    async () => {
      const r = await api<PurchaseOrder[]>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}/award/orders`);
      return r.status === 200 && r.body.length === 1 && r.body[0]!.number ? r.body : null;
    },
    'order created from the award (RfqAwarded → orders)',
    90_000
  );
  const order = orders[0]!;
  createdOrders.push(order.id);
  // The buyer order projection does not expose `source`; the link is proven by rfq's projection instead: orders
  // publishes OrderSubmitted{rfqAwardId} only for an order created from RfqAwarded (source = RFQ), and rfq then sets
  // the award to ORDER_CREATED and reports the real order id instead of the award id.
  const awardIds = award.rfq.award!.orderIds;
  const linked = await poll(
    async () => {
      const r = await api<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
      return r.status === 200 && r.body.award?.orderIds[0] === order.id ? r.body : null;
    },
    'award ORDER_CREATED (OrderSubmitted{rfqAwardId} → rfq)',
    90_000
  );
  expect(linked.award!.orderIds).toEqual([order.id]);
  expect(awardIds[0], 'award id was replaced by the order id').not.toBe(undefined);
  // Polled: on a heavily loaded dev machine the order read can time out (500) once.
  const placed = await poll(
    async () => {
      const r = await api<PurchaseOrder & { lines: PurchaseOrderLine[] }>(request, buyer, 'GET', `/api/v1/orders/${order.id}`);
      return r.status === 200 ? r.body : null;
    },
    `GET /orders/${order.id}`,
    60_000
  );
  expect(placed.lines, 'order carries the three awarded lines (L3 mapped to a catalog product)').toHaveLength(3);
  // source = RFQ: the award path (RfqAwardService) is the only writer of priceSource "przetarg" and of orders.source.
  expect(placed.lines.map((l) => l.priceSource), 'every line priced by the tender (source RFQ)').toEqual(['przetarg', 'przetarg', 'przetarg']);
  expect(placed.lines.map((l) => l.masterProductId).sort()).toEqual([FILM, TAPE, GLOVES].sort());
  const price = (id: string) => placed.lines.find((l) => l.masterProductId === id)!.unitPrice;
  expect([price(FILM), price(TAPE), price(GLOVES)].map(Number), 'awarded bid prices of Agro-Pol').toEqual([29.4, 5.2, 24.9]);
  if (placed.source !== undefined) expect(placed.source).toBe('RFQ');
  else test.info().annotations.push({ type: 'note', description: 'orders.source = RFQ is stored but not exposed by GET /orders/{id}; asserted via lines.priceSource = "przetarg" + award ↔ order link' });

  await page.goto(`/buyer/requests/${rfqId}/result`);
  await expect(page.getByText(order.number).first()).toBeVisible(AFTER_RELOAD);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e02-result.png', fullPage: true });

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
