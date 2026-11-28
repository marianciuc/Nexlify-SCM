import { expect, test, type APIRequestContext } from '@playwright/test';

import {
  api,
  apiOk,
  cancelOrders,
  dltGrowth,
  dltTotals,
  ensureStock,
  poll,
  realBackendOnly,
  session as apiLogin,
  ssoLogin,
  track5xx,
  type ApiSession,
} from './real-backend-helpers';

/**
 * E2E-02b "award with a split" (vault note 16 §3, flow 43 §3, note 23 §4.3 / I11) against the REAL backend. Opt-in:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e10-split-award.spec.ts
 *
 * The tender of E2E-02 (L1 stretch film 40 szt., L2 packing tape 100 szt., L3 free text "nitrile gloves" 10 op.),
 * but Agro-Pol offers L1 only partially (25 of 40). Mega-Trade offers L1 (25) and L2. The purchaser closes the bidding,
 * and splits L1 by quantity: Agro-Pol 25 + Mega-Trade 15 (the rest of the line, shortened from its 25); L2 and L3
 * (mapped to the gloves master product) go to Agro-Pol. Checkpoints:
 *   1. I11 guards: Σ awarded L1 > 40 and more than a bid offers → 422 AWARD_QTY_EXCEEDED, nothing awarded;
 *   2. re-quote of only the awarded lines (DLG-116, `POST /award/quote`) gives one row per future order (two sellers);
 *   3. award confirmed in the UI (SCR-120 → DLG-117): two awards → two `RfqAwarded` → two orders (A and C);
 *   4. tender lines AWARDED (L1 = 25 + 15 = 40), bid A ACCEPTED, bid C PARTIALLY_ACCEPTED;
 *   5. each order carries exactly its share (priceSource "przetarg", bid prices) and runs the ordinary saga
 *      (reservation → AWAITING_PAYMENT with invoices), the result page lists both; no DLT record on rfq ↔ orders.
 * The orders are cancelled at the end (the tender is AWARDED; on a failed run an open tender is cancelled).
 */
realBackendOnly();

const AFTER_RELOAD = { timeout: 60_000 };
const SPEC = 'E2E-02b';
const BUYER = 'purchaser@baltyk.pl';
const SELLER_A = 'sales@agropol.pl';
const SELLER_C = 'sales@megatrade.pl';
const AGRO_POL = '00000000-0000-0000-0000-000000000020';
const MEGA_TRADE = '00000000-0000-0000-0000-000000000030';
const FILM = '20000000-0000-0000-0000-000000000001'; // Folia stretch 23 µm, 500 mm, 2,4 kg (both sellers)
const TAPE = '20000000-0000-0000-0000-000000000002'; // Taśma pakowa 48 mm × 66 m, brązowa (both sellers)
const GLOVES = '20000000-0000-0000-0000-000000000005'; // Rękawice nitrylowe M (Agro-Pol) — substitute for L3

/** Stock the two orders reserve (Allocator: one warehouse per order — Agro-Pol's lines all live in SZC1). */
const STOCK = [
  { email: 'warehouse@agropol.pl', productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg', warehouseCode: 'SZC1', minAvailable: 25, unitPrice: '18.00' },
  { email: 'warehouse@agropol.pl', productName: 'Taśma pakowa 48 mm × 66 m, brązowa', warehouseCode: 'SZC1', minAvailable: 100, unitPrice: '3.10' },
  { email: 'warehouse@agropol.pl', productName: 'Rękawice nitrylowe M, 100 szt.', warehouseCode: 'SZC1', minAvailable: 10, unitPrice: '15.20' },
  { email: 'warehouse@megatrade.pl', productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg', warehouseCode: 'GDA1', minAvailable: 15, unitPrice: '18.00' },
];

interface RfqLine {
  id: string;
  source: string;
  quantity: number | string;
  awardStatus?: string;
  awardedQuantity?: number | string;
}
interface BuyerRfq {
  id: string;
  number: string;
  status: string;
  lines: RfqLine[];
  bids: { id: string; sellerId: string; status: string }[];
  mode: string;
  plan: PlanLine[] | null;
  award: { orderIds: string[]; mode: string; totalNet: string } | null;
}
interface SellerRfq {
  lines: { id: string; matchedOfferId: string | null }[];
}
interface PlanLine {
  rfqLineId: string;
  sellerId: string;
  quantity: number;
  mappedProductId: string | null;
}
interface RequoteRow {
  sellerId: string;
  linesCount: number;
  fromBid: string;
  current: string;
}
interface AwardOrder {
  id: string;
  number: string;
  status: string;
  seller: { id: string };
}
interface PurchaseOrder {
  id: string;
  number: string;
  status: string;
  riskReview: boolean;
  seller: { id: string };
  lines: { masterProductId: string; quantity: number; unitPrice: string; priceSource: string }[];
  invoices: unknown[];
}
interface CatalogProduct {
  offers: { id: string; seller: { id: string } }[];
}

const createdOrders: string[] = [];
let rfqId: string | null = null;

test.afterAll(async ({ request }) => {
  test.setTimeout(120_000);
  await cancelOrders(request, BUYER, createdOrders);
  if (!rfqId) return;
  const buyer = await apiLogin(request, BUYER);
  const rfq = await api<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
  if (rfq.status === 200 && ['DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING'].includes(rfq.body.status)) {
    await api(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/cancel`, { rfqId, reason: 'OTHER', message: `${SPEC} cleanup` });
  }
});

async function offerOf(request: APIRequestContext, buyer: ApiSession, view: SellerRfq, lineId: string, productId: string, sellerId: string): Promise<string> {
  const matched = view.lines.find((l) => l.id === lineId)?.matchedOfferId;
  if (matched) return matched;
  const product = await apiOk<CatalogProduct>(request, buyer, 'GET', `/api/v1/catalog/master-products/${productId}`);
  const offer = product.offers.find((o) => o.seller.id === sellerId);
  expect(offer, `offer of ${sellerId} for ${productId}`).toBeTruthy();
  return offer!.id;
}

const RFQ_DLT = ['orders/rfq-events', 'rfq/order-events'];

test('E2E-02b: tender split by quantity → two awards → two orders (A and C), line AWARDED 25 + 15', async ({ page, request }) => {
  test.setTimeout(480_000);
  const failures = track5xx(page);
  const dltBefore = await dltTotals(request);
  for (const { email, ...stock } of STOCK) {
    const received = await ensureStock(request, email, { ...stock, spec: SPEC });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${stock.productName} into ${stock.warehouseCode} (precondition)` });
  }
  const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const title = `E2E-02b podział ${stamp}`;

  // 1. Purchaser drafts a tender that allows partial quantities and a per-line (split) award, and publishes it.
  const buyer = await apiLogin(request, BUYER);
  const draft = await apiOk<BuyerRfq>(request, buyer, 'POST', '/api/v1/rfq', {
    params: { title, deadline: new Date(Date.now() + 26 * 3600_000).toISOString(), currency: 'PLN', scope: 'INVITED', targetPriceVisible: false, partialQuantities: true, substitutesAllowed: true, awardPerLine: true, earlyAward: false },
    lines: [
      { id: 'l1', name: '', source: 'CATALOG', masterProductId: FILM, quantity: 40, unit: 'szt.', targetPrice: '30.00' },
      { id: 'l2', name: '', source: 'CATALOG', masterProductId: TAPE, quantity: 100, unit: 'szt.', targetPrice: '5.00' },
      { id: 'l3', name: 'Rękawice nitrylowe jednorazowe, rozmiar M, op. 100 szt.', source: 'DESCRIPTIVE', masterProductId: null, quantity: 10, unit: 'op.', targetPrice: '25.00', specification: 'bezpudrowe, EN 455' },
    ],
    invitedSellerIds: [AGRO_POL, MEGA_TRADE],
  });
  rfqId = draft.id;
  const [l1, l2, l3] = draft.lines as [RfqLine, RfqLine, RfqLine];
  expect(draft.lines.map((l) => l.awardStatus), 'lines start OPEN (note 23 §3)').toEqual(['OPEN', 'OPEN', 'OPEN']);
  expect((await apiOk<BuyerRfq>(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/publish`)).status).toBe('PUBLISHED');

  // 2. Agro-Pol: L1 only 25 of 40 (partial), L2 in full, L3 with a catalog substitute. Mega-Trade: L1 25, L2.
  const validUntil = new Date(Date.now() + 10 * 86400_000).toISOString();
  const sellerA = await apiLogin(request, SELLER_A);
  const viewA = await apiOk<SellerRfq>(request, sellerA, 'GET', `/api/v1/rfq/${rfqId}`);
  const glovesA = await offerOf(request, buyer, { lines: [] }, l3.id, GLOVES, AGRO_POL);
  const bidA = await apiOk<{ status: string }>(request, sellerA, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    notes: SPEC,
    submit: true,
    lines: [
      { rfqLineId: l1.id, offerId: await offerOf(request, buyer, viewA, l1.id, FILM, AGRO_POL), unitPrice: '29.40', quantity: 25, leadTimeDays: 2, skipped: false },
      { rfqLineId: l2.id, offerId: await offerOf(request, buyer, viewA, l2.id, TAPE, AGRO_POL), unitPrice: '5.20', quantity: 100, leadTimeDays: 2, skipped: false },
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
  const sellerC = await apiLogin(request, SELLER_C);
  const viewC = await apiOk<SellerRfq>(request, sellerC, 'GET', `/api/v1/rfq/${rfqId}`);
  const bidC = await apiOk<{ status: string }>(request, sellerC, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    submit: true,
    lines: [
      { rfqLineId: l1.id, offerId: await offerOf(request, buyer, viewC, l1.id, FILM, MEGA_TRADE), unitPrice: '28.90', quantity: 25, leadTimeDays: 3, skipped: false },
      { rfqLineId: l2.id, offerId: await offerOf(request, buyer, viewC, l2.id, TAPE, MEGA_TRADE), unitPrice: '5.10', quantity: 100, leadTimeDays: 3, skipped: false },
      { rfqLineId: l3.id, skipped: true, quantity: 0 },
    ],
  });
  expect(bidC.status).toBe('SUBMITTED');

  // 3. Bidding ends (early close instead of waiting 26 h for the deadline, as in E2E-04) → CLOSED, comparison.
  const closed = await apiOk<BuyerRfq>(request, await apiLogin(request, BUYER), 'POST', `/api/v1/rfq/${rfqId}/close`);
  expect(closed.status).toBe('CLOSED');
  await ssoLogin(page, BUYER);
  await page.goto(`/buyer/requests/${rfqId}/compare`);
  await expect(page.getByText(/Agro-Pol/).first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(/Mega-Trade/).first()).toBeVisible();
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-compare.png', fullPage: true });

  // Checkpoint 1 — I11: per line Σ awarded ≤ requested and ≤ offered by each bid; a rejected plan awards nothing.
  const plan: PlanLine[] = [
    { rfqLineId: l1.id, sellerId: AGRO_POL, quantity: 25, mappedProductId: null },
    { rfqLineId: l1.id, sellerId: MEGA_TRADE, quantity: 15, mappedProductId: null },
    { rfqLineId: l2.id, sellerId: AGRO_POL, quantity: 100, mappedProductId: null },
    { rfqLineId: l3.id, sellerId: AGRO_POL, quantity: 10, mappedProductId: GLOVES },
  ];
  const withQty = (quantity: number) => plan.map((p) => (p.sellerId === MEGA_TRADE ? { ...p, quantity } : p));
  let b = await apiLogin(request, BUYER);
  for (const [quantity, why] of [[25, 'Σ L1 = 25 + 25 > 40'], [26, 'Mega-Trade offered 25']] as const) {
    const rejected = await api<{ code: string }>(request, b, 'POST', `/api/v1/rfq/${rfqId}/award`, { rfqId, mode: 'PerItem', plan: withQty(quantity) });
    expect(rejected.status, `${why}: ${rejected.text.slice(0, 300)}`).toBe(422);
    expect(rejected.body.code).toBe('AWARD_QTY_EXCEEDED');
  }
  expect((await apiOk<BuyerRfq>(request, b, 'GET', `/api/v1/rfq/${rfqId}`)).status, 'nothing awarded by a rejected plan').toBe('CLOSED');

  // Checkpoint 2 — re-quote of only the awarded lines: one future order (= delivery) per seller.
  const requote = await apiOk<RequoteRow[]>(request, b, 'POST', `/api/v1/rfq/${rfqId}/award/quote`, { plan });
  expect(requote.map((r) => [r.sellerId, r.linesCount]).sort()).toEqual([[AGRO_POL, 3], [MEGA_TRADE, 1]].sort());
  for (const row of requote) expect(Number(row.current), `fresh delivery quote of ${row.sellerId}`).toBeGreaterThan(0);

  // The buyer's split plan (the comparison matrix saves it, PATCH /evaluation) → award screen SCR-120.
  const saved = await apiOk<BuyerRfq>(request, b, 'PATCH', `/api/v1/rfq/${rfqId}/evaluation`, { mode: 'PerItem', plan });
  expect(saved.plan).toHaveLength(4);

  // Checkpoint 3 — award in the UI: DLG-116 re-quote accepted, DLG-117 confirms two orders.
  await page.goto(`/buyer/requests/${rfqId}/award`);
  await expect(page.getByText('Przyszłe zamówienia (2)').first()).toBeVisible(AFTER_RELOAD);
  await page.getByRole('button', { name: 'Odśwież wycenę dostawy' }).click();
  const requoteDialog = page.getByRole('dialog');
  await expect(requoteDialog.getByText('Nowa wycena dostawy')).toBeVisible();
  const accepted = page.waitForResponse((r) => r.url().endsWith(`/api/v1/rfq/${rfqId}/award/quote/accept`) && r.request().method() === 'POST');
  await requoteDialog.getByRole('button', { name: 'Akceptuj' }).click();
  expect((await accepted).status(), 'POST /award/quote/accept').toBeLessThan(300);
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-award.png', fullPage: true });
  await page.getByRole('button', { name: 'Przydziel', exact: true }).click();
  const confirm = page.getByRole('dialog');
  await expect(confirm.getByText('Zostaną utworzone 2 zamówienia', { exact: false })).toBeVisible();
  const awardCall = page.waitForResponse((r) => r.url().endsWith(`/api/v1/rfq/${rfqId}/award`) && r.request().method() === 'POST');
  await confirm.getByRole('button', { name: 'Przydziel i utwórz zamówienia' }).click();
  const awardRes = await awardCall;
  expect(awardRes.status(), 'POST /rfq/{id}/award').toBe(200);
  const awarded = (await awardRes.json()) as { rfq: BuyerRfq; orders: AwardOrder[] };
  expect(awarded.rfq.status).toBe('AWARDED');
  expect(awarded.rfq.award?.mode).toBe('PerItem');
  expect(awarded.orders.map((o) => o.seller.id).sort(), 'two awards: one per seller').toEqual([AGRO_POL, MEGA_TRADE].sort());

  // Checkpoint 4 — line and bid statuses (flow 43 §3).
  b = await apiLogin(request, BUYER);
  const after = await apiOk<BuyerRfq>(request, b, 'GET', `/api/v1/rfq/${rfqId}`);
  expect(after.lines.map((l) => [l.id, l.awardStatus, Number(l.awardedQuantity)])).toEqual([
    [l1.id, 'AWARDED', 40],
    [l2.id, 'AWARDED', 100],
    [l3.id, 'AWARDED', 10],
  ]);
  const bidStatus = (seller: string) => after.bids.find((x) => x.sellerId === seller)?.status;
  expect(bidStatus(AGRO_POL)).toBe('ACCEPTED');
  expect(bidStatus(MEGA_TRADE), 'Mega-Trade won part of L1 only').toBe('PARTIALLY_ACCEPTED');

  // Checkpoint 5 — two RfqAwarded → orders creates two orders (source RFQ), linked back to the awards.
  const orders = await poll(
    async () => {
      const r = await api<AwardOrder[]>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}/award/orders`);
      return r.status === 200 && r.body.length === 2 && r.body.every((o) => o.number) ? r.body : null;
    },
    'two orders created from the split award (2 × RfqAwarded → orders)',
    120_000
  );
  createdOrders.push(...orders.map((o) => o.id));
  const linked = await poll(
    async () => {
      const r = await api<BuyerRfq>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}`);
      const ids = r.body.award?.orderIds ?? [];
      return r.status === 200 && ids.length === 2 && orders.every((o) => ids.includes(o.id)) ? r.body : null;
    },
    'both awards ORDER_CREATED (OrderSubmitted{rfqAwardId} → rfq)',
    90_000
  );
  expect(linked.award!.orderIds).toHaveLength(2);

  const expected: Record<string, Record<string, [number, number]>> = {
    [AGRO_POL]: { [FILM]: [25, 29.4], [TAPE]: [100, 5.2], [GLOVES]: [10, 24.9] },
    [MEGA_TRADE]: { [FILM]: [15, 28.9] },
  };
  let filmTotal = 0;
  for (const ref of orders) {
    const order = await poll(
      async () => {
        const r = await api<PurchaseOrder>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/orders/${ref.id}`);
        if (r.status !== 200) return null;
        // the ordinary saga: reservation (FEFO) → AWAITING_PAYMENT with invoices; RiskPolicy may hold it in DRAFT
        return (r.body.status === 'AWAITING_PAYMENT' && r.body.invoices.length > 0) || (r.body.status === 'DRAFT' && r.body.riskReview) ? r.body : null;
      },
      `order ${ref.number} through the saga`,
      120_000
    );
    if (order.status === 'DRAFT') test.info().annotations.push({ type: 'risk', description: `${order.number}: held by RiskPolicy (DRAFT, riskReview) — buyer at a risk limit on the shared stand` });
    const want = expected[order.seller.id]!;
    expect(Object.fromEntries(order.lines.map((l) => [l.masterProductId, [Number(l.quantity), Number(l.unitPrice)]])), `lines of ${order.number}`).toEqual(want);
    expect(order.lines.every((l) => l.priceSource === 'przetarg'), 'priced by the tender (source RFQ)').toBe(true);
    filmTotal += Number(order.lines.find((l) => l.masterProductId === FILM)?.quantity ?? 0);
  }
  expect(filmTotal, 'L1 across both orders = 25 + 15').toBe(40);

  await page.goto(`/buyer/requests/${rfqId}/result`);
  for (const o of orders) await expect(page.getByText(o.number).first()).toBeVisible(AFTER_RELOAD);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-result.png', fullPage: true });

  const grown = dltGrowth(dltBefore, await dltTotals(request));
  expect(Object.fromEntries(Object.entries(grown).filter(([k]) => RFQ_DLT.includes(k))), 'no rfq ↔ orders record in *.DLT').toEqual({});
  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
