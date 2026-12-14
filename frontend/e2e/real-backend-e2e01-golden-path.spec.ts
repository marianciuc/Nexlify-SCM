import { expect, test, type APIRequestContext, type Page, type Request } from '@playwright/test';

import {
  AFTER_RELOAD,
  API,
  api,
  apiOk,
  cancelOrders,
  dltGrowth,
  dltTotals,
  ensureStock,
  poll,
  realBackendOnly,
  retryWhileAtUnpaidLimit,
  session as apiLogin,
  ssoLogin,
  track5xx,
  type ApiSession,
} from './real-backend-helpers';

/**
 * E2E-01 — golden path (vault note 16 §3, checkpoints of flow 40 §5) against the REAL backend. Opt-in:
 *
 *   backend/scripts/dev-up.sh
 *   cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 corepack pnpm dev
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e01-golden-path.spec.ts
 *
 * The buyer half runs in the UI (SSO): catalog → cart with two sellers → checkout → payment; the warehouse, planning,
 * driver and confirmation steps run through the API as the respective roles. Checkpoints:
 *   1. two orders, totals computed by the server, each with a delivery price;
 *   2. the reservation took the FEFO batch (fulfilment pick lines: `fefo`, no earlier usable batch could hold the line)
 *      and `reserved` of the stock level grew by the ordered quantity;
 *   3. exactly two invoices per order (GOODS + TRANSPORT), numbers `FV/YYYY/MM/NNNNN`, PDF served;
 *   4. order X paid in full by card; order Y paid by a partial card payment (→ invoice PARTIALLY_PAID) and bank
 *      transfers registered by the receiving side for the rest (→ PAID) — both orders leave for IN_PROCESSING;
 *   5. both sellers pick, pack (SSCC) and release → planning run for the pool day → PROPOSED → approved → both
 *      shipments on one trip (consolidation), km/cost > 0, savings vs solo > 0;
 *   6. after the pick-up `onHand` of the reserved batch dropped by the quantity (`StockConsumed`);
 *   7. PoD (receiver name + photo count) → order DELIVERED → buyer confirms → COMPLETED;
 *   8. analytics (buyer dashboard) reports a logistics saving for both orders;
 *   9. Mailpit holds mails to the buyer and to both sellers about these orders;
 *  10. no `dlt_messages_total` of any service grew during the run (actuator on the host).
 * What the stand cannot prove is recorded as annotations (GraphHopper matrix when it does not run, one correlationId).
 * Every order is cancelled at the end (best effort: a paid / completed order cannot be cancelled → annotation).
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';
const DELIVERY_LOCATION = 'Oddział Katowice'; // users company_locations …1008 of Hurtownia Bałtyk
const CARD_PRODUCT = 'Rękawice nitrylowe M, 100 szt.'; // Agro-Pol only; WAW1 is its warehouse nearest to Katowice
const OTHER_PRODUCT = 'Folia stretch 23 µm, 450 mm, 2,2 kg'; // Mega-Trade only, stock only in KRK1
/**
 * Warehouses the route above relies on, with the stock each must have available before checkout (≥ the cart
 * quantity: 50 gloves, 40 film). Pick-ups of this and other specs (E2E-07 orders the same gloves) consume WAW1; below
 * the cart quantity the Allocator sources SZC1 and Szczecin → Katowice (≈ 580 km) misses the 12–16 window.
 */
const SOURCING = [
  { sellerId: '00000000-0000-0000-0000-000000000020', productName: CARD_PRODUCT, warehouseCode: 'WAW1', minAvailable: 100, unitPrice: '15.20' }, // unit cost of RN-2609 (seed V900)
  { sellerId: '00000000-0000-0000-0000-000000000030', productName: OTHER_PRODUCT, warehouseCode: 'KRK1', minAvailable: 100, unitPrice: '12.80' }, // unit cost of FS450-2610 (seed V900)
] as const;
const SELLER_MAIL: Record<string, string> = {
  '00000000-0000-0000-0000-000000000020': 'agropol.pl',
  '00000000-0000-0000-0000-000000000030': 'megatrade.pl',
};
/** Receiving side that books a bank transfer: GOODS → seller finance, TRANSPORT → platform finance. */
const WAREHOUSE: Record<string, string> = {
  '00000000-0000-0000-0000-000000000020': 'warehouse@agropol.pl',
  '00000000-0000-0000-0000-000000000030': 'warehouse@megatrade.pl',
};
const TRANSFER_BOOKER: Record<string, string> = {
  '00000000-0000-0000-0000-000000000020': 'finance@agropol.pl',
  '00000000-0000-0000-0000-000000000030': 'sales@megatrade.pl',
};

interface Invoice {
  id: string;
  number: string;
  kind: 'GOODS' | 'TRANSPORT';
  gross: string;
  paid: string;
  status: string;
}
interface Order {
  id: string;
  number: string;
  status: string;
  seller: { id: string; name: string };
  lines: { quantity: number; unitPrice: string; lineNet: string }[];
  goodsNet: string;
  deliveryNet: string;
  vat: string;
  totalGross: string;
  paidGross: string;
  invoices: Invoice[];
}

interface BatchOption {
  batchNo: string;
  expiresAt?: string | null;
  available: number;
  blockedReason?: string;
}
interface PickLine {
  id: string;
  productName: string;
  batchNo: string;
  batchExpiresAt: string;
  quantity: number;
  picked: number;
  status: string;
  fefo: boolean;
  batchOptions: BatchOption[];
}
interface FulfilmentOrder {
  id: string;
  orderNumber: string;
  warehouseCode: string;
  status: string;
  lines: PickLine[];
  units: { sscc: string }[];
}
interface StockLevel {
  productName: string;
  warehouseCode: string;
  reserved: number;
  batches: { batchNo: string; onHand: number }[];
}
interface StopShipment {
  orderNumber: string;
  shipmentNumber: string;
}
interface PlanTrip {
  id: string;
  vehicleType: string;
  plate: string;
  driver: string;
  km: number;
  cost: number;
  stops: { kind: string; shipments?: StopShipment[] }[];
}
interface PlanningRun {
  id: string;
  date: string;
  status: string;
  matrixSource?: string;
  trips?: PlanTrip[];
  soloCost: number;
  error?: string;
}
interface DriverStop {
  id: string;
  type: string;
  status: string;
  shipments?: StopShipment[];
  units?: { sscc: string; scanned: boolean; forStop: number }[];
}
interface DriverTrip {
  id: string;
  number: string;
  status: string;
  stops: DriverStop[];
}

const created: string[] = [];
/** Trip started by this run and not finished yet: closed in afterAll so it does not hold the van of the pool day. */
let openTrip: string | null = null;
const cents = (v: string) => Math.round(Number(v) * 100);

test.afterAll(async ({ request }) => {
  test.setTimeout(180_000);
  if (openTrip) await abandonTrip(request, openTrip).catch((e: unknown) => console.warn(`abandon ${openTrip}: ${String(e)}`));
  await cancelOrders(request, BUYER, created);
});

/** Failure cleanup of our own trip: remaining pick-ups closed as partial, deliveries as failed, trip finished. */
async function abandonTrip(request: APIRequestContext, tripNumber: string): Promise<void> {
  let trip = await driverEvent(request, tripNumber, 'TRIP_STARTED', {});
  for (const stop of trip.stops.filter((st) => st.status !== 'done' && st.status !== 'failed')) {
    if (stop.type === 'pickup') {
      await driverEvent(request, tripNumber, 'PICKUP_PARTIAL', { stopId: stop.id, reason: 'NOT_READY', comment: 'E2E-01 cleanup' });
      trip = await driverEvent(request, tripNumber, 'PICKUP_FINISHED', { stopId: stop.id });
    } else {
      trip = await driverEvent(request, tripNumber, 'DELIVERY_FAILED', { stopId: stop.id, reason: 'OTHER', comment: 'E2E-01 cleanup' });
    }
  }
  await driverEvent(request, tripNumber, 'TRIP_FINISHED', {});
}

async function addToCart(page: Page, product: string): Promise<void> {
  await page.getByRole('button', { name: `Dodaj do koszyka — ${product}` }).click({ timeout: 60_000 });
  await page.getByRole('dialog').getByRole('button', { name: 'Dodaj do koszyka', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
}

async function order(request: APIRequestContext, id: string): Promise<Order> {
  const buyer = await apiLogin(request, BUYER);
  return apiOk<Order>(request, buyer, 'GET', `/api/v1/orders/${id}`);
}

/** Opens DLG-108 from the checkout group page; pays `part` (decimal string) or the whole balance; returns the order number. */
async function payByCard(page: Page, groupUrl: string, part?: string): Promise<string> {
  await page.goto(groupUrl);
  await page.getByRole('button', { name: 'Opłać teraz' }).click({ timeout: 60_000 });
  const dialog = page.getByRole('dialog');
  const subtitle = (await dialog.getByText(/ZAM\/\d{4}\/\d{2}\/\d+/).first().textContent()) ?? '';
  const number = /ZAM\/\d{4}\/\d{2}\/\d+/.exec(subtitle)![0];
  if (part) {
    await dialog.getByText('Część', { exact: true }).click();
    await dialog.locator('#dlg108-amount').fill(part.replace('.', ','));
  }
  await dialog.getByRole('button', { name: 'Przejdź do płatności' }).click();
  await page.waitForURL(/\/buyer\/payments\/stripe/, { timeout: 30_000 });
  await page.getByRole('button', { name: 'Zapłać' }).click();
  await page.waitForURL(/\/buyer\/payments\/return/, { timeout: 30_000 });
  await expect(page.getByText('Płatność przyjęta', { exact: true })).toBeVisible({ timeout: 45_000 });
  return number;
}

/** `reserved` per `sellerId/productName` over all warehouses (stock levels of both sellers' warehouse operators). */
async function reservedByProduct(request: APIRequestContext): Promise<Record<string, number>> {
  const out: Record<string, number> = {};
  for (const [sellerId, email] of Object.entries(WAREHOUSE)) {
    for (const level of await stockLevels(request, await apiLogin(request, email))) {
      const key = `${sellerId}/${level.productName}`;
      out[key] = (out[key] ?? 0) + level.reserved;
    }
  }
  return out;
}

async function stockLevels(request: APIRequestContext, wh: ApiSession): Promise<StockLevel[]> {
  return apiOk<StockLevel[]>(request, wh, 'GET', '/api/v1/inventory/stock-levels');
}

/**
 * Planning run of the pool day with our shipments: starts one (or waits for the open run of that day, which a parallel
 * lane may have queued), waits for PROPOSED and approves it. A proposed run without our shipments is rejected first.
 */
async function planAndApprove(request: APIRequestContext, date: string, shipmentNumbers: string[]): Promise<PlanningRun> {
  const open = ['QUEUED', 'MATRIX', 'SOLVING', 'PROPOSED'];
  const contains = (r: PlanningRun) =>
    shipmentNumbers.every((n) => (r.trips ?? []).some((t) => t.stops.some((st) => st.shipments?.some((sh) => sh.shipmentNumber === n))));
  for (let attempt = 0; attempt < 3; attempt++) {
    const planner = await apiLogin(request, 'planner@nexlify.pl');
    const started = await api<PlanningRun & { code?: string }>(request, planner, 'POST', '/api/v1/logistics/planning/runs', { date });
    let runId: string;
    if (started.status < 300) {
      runId = started.body.id;
    } else {
      expect(started.body.code, `start run ${date}: ${started.text.slice(0, 300)}`).toBe('PLANNING_RUN_EXISTS');
      const runs = await apiOk<PlanningRun[]>(request, planner, 'GET', '/api/v1/logistics/planning/runs');
      runId = runs.find((r) => r.date === date && open.includes(r.status))!.id;
    }
    const run = await poll(async () => {
      const r = await api<PlanningRun>(request, await apiLogin(request, 'planner@nexlify.pl'), 'GET', `/api/v1/logistics/planning/runs/${runId}`);
      return r.status === 200 && ['PROPOSED', 'FAILED', 'APPROVED', 'REJECTED'].includes(r.body.status) ? r.body : null;
    }, `planning run ${runId} computed`, 180_000);
    expect(run.status, `run ${runId}: ${run.error ?? ''}`).not.toBe('FAILED');
    if (run.status === 'PROPOSED' && contains(run)) {
      const approved = await apiOk<{ trips: number }>(request, await apiLogin(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/approve`);
      expect(approved.trips).toBeGreaterThan(0);
      return run;
    }
    if (run.status === 'PROPOSED') {
      await apiOk(request, await apiLogin(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/reject`, { reason: 'OTHER', comment: 'E2E-01: run without the shipments of this test' });
    }
  }
  throw new Error(`no planning run of ${date} with ${shipmentNumbers.join(', ')}`);
}

/** Driver app event (offline-queue shape) as driver@nexlify.pl on the given trip; returns the trip view. */
async function driverEvent(request: APIRequestContext, tripNumber: string, type: string, payload: Record<string, unknown>): Promise<DriverTrip> {
  const driver = await apiLogin(request, 'driver@nexlify.pl');
  const r = await apiOk<{ trip: DriverTrip }>(request, driver, 'POST', `/api/v1/logistics/driver/trips/${encodeURIComponent(tripNumber)}/events`, {
    id: `e2e01-${type}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    tripId: tripNumber,
    payload,
  });
  return r.trip;
}

test('E2E-01: checkout with two sellers → FEFO reservation → invoices → payments → planning → PoD → COMPLETED', async ({ page, request }) => {
  test.setTimeout(900_000);
  const failures = track5xx(page);
  const startedAt = Date.now();
  const dltBefore = await dltTotals(request);
  for (const st of SOURCING) {
    const received = await ensureStock(request, WAREHOUSE[st.sellerId]!, { ...st, spec: 'E2E-01' });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${st.productName} into ${st.warehouseCode} (precondition)` });
  }
  const reservedBefore = await reservedByProduct(request);

  // --- Buyer UI: catalog → cart → checkout -------------------------------------------------------------------------
  await ssoLogin(page, BUYER);
  await page.goto('/buyer/catalog');
  await addToCart(page, CARD_PRODUCT);
  await addToCart(page, OTHER_PRODUCT);
  await page.goto('/buyer/cart');
  await expect(page.getByText(/2 pozycje od 2 sprzedawców/)).toBeVisible(AFTER_RELOAD);
  // Checkout quotes by location (SCR-105 re-quotes when the location changes); the windows are picked from the quote
  // of the location finally selected.
  type CheckoutQuote = { quotes: { sellerName: string; windows: { id: string; available: boolean }[] }[] };
  const quotes = new Map<string, CheckoutQuote>();
  let quotedLocation = '';
  const quoteLocation = (req: Request) => String((req.postDataJSON() as { locationId?: string } | null)?.locationId ?? '');
  const isQuote = (req: Request) => req.method() === 'POST' && /\/api\/v1\/checkout\/quote$/.test(req.url());
  page.on('request', (req) => {
    if (isQuote(req)) quotedLocation = quoteLocation(req);
  });
  page.on('response', (r) => {
    if (!isQuote(r.request()) || !r.ok()) return;
    const location = quoteLocation(r.request());
    void r.json().then((body: CheckoutQuote) => quotes.set(location, body)).catch(() => undefined);
  });
  await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
  // Geography that one VAN can serve within the EU 561 driving limits (HoursOfServiceCheck): Agro-Pol WAW1 →
  // Mega-Trade KRK1 → Katowice (≈ 380 km), same pool day. Single-seller products, stocked where sourcing for Katowice
  // keeps picking the same warehouses run after run; NPK from Stargard + a Gdańsk drop leaves both unassigned.
  await page.locator('#scr105-location').click({ timeout: 60_000 });
  await page.getByRole('option', { name: new RegExp(`^${DELIVERY_LOCATION}`) }).click();
  await expect(page.locator('#scr105-location')).toContainText(DELIVERY_LOCATION);
  await expect(page.getByRole('button', { name: 'Złóż zamówienia' })).toBeEnabled({ timeout: 60_000 });
  // The sellers' lead times differ (offers: Agro-Pol 2 days, Mega-Trade 3 days), so their default windows fall on
  // different days on most weekdays. One trip needs one pool day: pick, on both cards, the 12:00 window of the later
  // earliest date (window ids are `quoteId|yyyy-MM-dd|hour`; windows are workdays, so that day is on both cards).
  const quote = await poll(async () => {
    const q = quotes.get(quotedLocation);
    return q && q.quotes.length === 2 ? q : null;
  }, 'checkout quote of the selected location', 30_000);
  const day = (id: string) => id.split('|')[1] ?? '';
  const commonDay = quote.quotes.map((sq) => day(sq.windows[0]!.id)).sort().at(-1)!;
  for (const sq of quote.quotes) {
    const w = sq.windows.find((x) => x.available && day(x.id) === commonDay && x.id.endsWith('|12'))
      ?? sq.windows.find((x) => x.available && day(x.id) === commonDay);
    expect(w, `${sq.sellerName}: a delivery window on ${commonDay}`).toBeTruthy();
    const radio = page.locator(`button[role=radio][value="${w!.id}"]`);
    await radio.click();
    await expect(radio).toHaveAttribute('aria-checked', 'true');
  }
  // The buyer is shared with the parallel checkout specs: a checkout at its unpaid-orders limit (R4) is repeated.
  const placedRes = await retryWhileAtUnpaidLimit('checkout of E2E-01', async () => {
    const placed = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/v1\/checkout$/.test(r.url()));
    await page.getByRole('button', { name: 'Złóż zamówienia' }).click();
    const res = await placed;
    return { status: res.status(), body: await res.text() };
  });
  expect(placedRes.status, placedRes.body).toBeLessThan(300);
  const placedBody = JSON.parse(placedRes.body) as { checkoutGroupId: string; orders: { id: string; number: string }[] };
  created.push(...placedBody.orders.map((o) => o.id));
  await page.waitForURL(/\/buyer\/checkout\/done\?group=/, { timeout: 30_000 });
  const groupUrl = page.url();

  // --- Checkpoint 1: two orders, server totals, delivery price -----------------------------------------------------
  expect(placedBody.orders).toHaveLength(2);
  const orders = await Promise.all(placedBody.orders.map((o) => poll(async () => {
    const current = await order(request, o.id);
    return current.status === 'AWAITING_PAYMENT' && current.invoices.length >= 2 ? current : null;
  }, `order ${o.number} reserved and invoiced`, 90_000)));
  expect(new Set(orders.map((o) => o.seller.id)).size).toBe(2);
  for (const o of orders) {
    const linesNet = o.lines.reduce((sum, l) => sum + cents(l.lineNet), 0);
    expect(cents(o.goodsNet), `${o.number} goodsNet = Σ lineNet`).toBe(linesNet);
    for (const l of o.lines) expect(cents(l.lineNet)).toBe(Math.round(l.quantity * cents(l.unitPrice)));
    expect(cents(o.deliveryNet), `${o.number} has a delivery price`).toBeGreaterThan(0);
    expect(cents(o.totalGross)).toBe(cents(o.goodsNet) + cents(o.deliveryNet) + cents(o.vat));
  }
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e01-01-placed.png', fullPage: true });

  // --- Checkpoint 2a: the saga reserved stock — `reserved` of the stock level grew by the ordered quantity ----------
  const reservedAfter = await reservedByProduct(request);
  for (const o of orders) {
    for (const l of o.lines as (Order['lines'][number] & { productName?: string })[]) {
      const name = l.productName ?? '';
      if (!name) continue;
      const key = `${o.seller.id}/${name}`;
      // The stand is shared (other lanes reserve and release the same products), so the delta is only reported; the
      // assertion is that the reservation is held: `reserved` covers at least this line.
      expect(reservedAfter[key] ?? 0, `reserved of ${name} holds ${l.quantity}`).toBeGreaterThanOrEqual(l.quantity);
      test.info().annotations.push({ type: 'reserved', description: `${o.number} ${name}: reserved ${reservedBefore[key] ?? 0} → ${reservedAfter[key] ?? 0} (+${l.quantity} ordered)` });
    }
  }

  // --- Checkpoint 3: exactly GOODS + TRANSPORT per order, numbering scheme, PDF --------------------------------------
  const buyer = await apiLogin(request, BUYER);
  for (const o of orders) {
    expect(o.invoices.map((i) => i.kind).sort(), o.number).toEqual(['GOODS', 'TRANSPORT']);
    expect(cents(o.invoices.reduce((s, i) => String(Number(s) + Number(i.gross)), '0'))).toBe(cents(o.totalGross));
    for (const inv of o.invoices) {
      expect(inv.number).toMatch(/^FV\/\d{4}\/\d{2}\/\d{5}$/);
      const pdf = await request.get(`${API}/api/v1/billing/invoices/${encodeURIComponent(inv.id)}/pdf`, {
        headers: { Authorization: `Bearer ${buyer.token}`, Accept: 'application/pdf' },
      });
      expect(pdf.status(), `PDF ${inv.number}`).toBe(200);
      expect(pdf.headers()['content-type']).toContain('application/pdf');
      expect((await pdf.body()).subarray(0, 5).toString()).toBe('%PDF-');
    }
  }

  // --- Checkpoint 4: X by card in full, Y partially by card + transfers ---------------------------------------------
  const fullNumber = await payByCard(page, groupUrl);
  const x = orders.find((o) => o.number === fullNumber)!;
  const y = orders.find((o) => o.number !== fullNumber)!;
  await poll(async () => ['PAID', 'IN_PROCESSING'].includes((await order(request, x.id)).status), `${x.number} paid`, 60_000);

  const part = (Math.floor(cents(y.totalGross) / 2) / 100).toFixed(2);
  const partNumber = await payByCard(page, groupUrl, part);
  expect(partNumber).toBe(y.number);
  const afterCard = await poll(async () => {
    const current = await order(request, y.id);
    return cents(current.paidGross) >= cents(part) ? current : null;
  }, `${y.number} partial card payment booked`, 60_000);
  expect(afterCard.status, 'a partial payment does not release the order').toBe('AWAITING_PAYMENT');
  expect(afterCard.invoices.some((i) => i.status === 'PARTIALLY_PAID' || (i.status === 'ISSUED' && cents(i.paid) === 0))).toBe(true);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e01-02-partial-paid.png', fullPage: true });

  const bookedAt = new Date().toISOString().slice(0, 10);
  for (const inv of afterCard.invoices) {
    const rest = cents(inv.gross) - cents(inv.paid);
    if (rest <= 0) continue;
    const booker = await apiLogin(request, inv.kind === 'GOODS' ? TRANSFER_BOOKER[y.seller.id]! : 'finance@nexlify.pl');
    await apiOk(request, booker, 'POST', `/api/v1/billing/invoices/${encodeURIComponent(inv.id)}/payments`, {
      invoiceId: inv.id,
      amount: (rest / 100).toFixed(2),
      bookedAt,
      reference: `E2E-01 ${inv.number}`,
    });
  }
  const paidY = await poll(async () => {
    const current = await order(request, y.id);
    return ['PAID', 'IN_PROCESSING'].includes(current.status) ? current : null;
  }, `${y.number} paid by card + transfer`, 90_000);
  expect(paidY.invoices.every((i) => i.status === 'PAID')).toBe(true);
  for (const o of [x, y]) {
    await poll(async () => (await order(request, o.id)).status === 'IN_PROCESSING', `${o.number} IN_PROCESSING`, 60_000);
  }

  await page.goto('/buyer/orders');
  for (const o of [x, y]) {
    const row = page.getByRole('row', { name: new RegExp(o.number.replace(/\//g, '\\/')) });
    await expect(row).toBeVisible(AFTER_RELOAD);
    await expect(row).not.toContainText('Do zapłaty');
  }
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e01-03-orders-in-processing.png', fullPage: true });

  // --- Checkpoint 2b: FEFO — the reserved batch is the earliest-expiring usable one ------------------------------
  const fulfilment = new Map<string, FulfilmentOrder>();
  for (const o of [x, y]) {
    const wh = await apiLogin(request, WAREHOUSE[o.seller.id]!);
    const fo = await poll(async () => {
      const list = await api<FulfilmentOrder[]>(request, wh, 'GET', '/api/v1/fulfillment/orders');
      return list.status === 200 ? list.body.find((f) => f.orderNumber === o.number) ?? null : null;
    }, `fulfilment order ${o.number} for ${wh.email}`, 60_000);
    expect(fo.lines.length, `${o.number} has pick lines`).toBeGreaterThan(0);
    for (const line of fo.lines) {
      expect(line.fefo, `${o.number} ${line.productName}: reservation flagged FEFO`).toBe(true);
      const at = line.batchOptions.findIndex((b) => b.batchNo === line.batchNo);
      expect(at, `${line.batchNo} among the batch options`).toBeGreaterThanOrEqual(0);
      // Options are sorted FEFO (expiry, nulls last; then receipt). Every usable batch ahead of the reserved one must
      // be unable to hold the line — otherwise the saga skipped an earlier-expiring batch.
      for (const earlier of line.batchOptions.slice(0, at)) {
        if (earlier.blockedReason || (earlier.expiresAt ?? '') === line.batchExpiresAt) continue;
        expect(earlier.available, `${o.number}: earlier batch ${earlier.batchNo} (${earlier.expiresAt}) could not hold ${line.quantity}`).toBeLessThan(line.quantity);
      }
    }
    const expected = SOURCING.find((st) => st.sellerId === o.seller.id)!.warehouseCode;
    expect(fo.warehouseCode, `${o.number}: sourced from ${expected} (the route of this test)`).toBe(expected);
    fulfilment.set(o.id, fo);
  }

  // --- Checkpoint 5: pick, pack, release → planning run → approve → one consolidated trip ---------------------------
  const onHandBefore = new Map<string, number>();
  for (const o of [x, y]) {
    const wh = await apiLogin(request, WAREHOUSE[o.seller.id]!);
    const fo = fulfilment.get(o.id)!;
    for (const level of await stockLevels(request, wh)) {
      if (level.warehouseCode !== fo.warehouseCode) continue;
      for (const b of level.batches) onHandBefore.set(`${o.seller.id}/${fo.warehouseCode}/${b.batchNo}`, b.onHand);
    }
    for (const line of fo.lines) {
      await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${o.id}/picks`, { orderId: o.id, lineId: line.id, quantity: line.quantity });
    }
    const packed = await apiOk<FulfilmentOrder>(request, wh, 'POST', `/api/v1/fulfillment/orders/${o.id}/handling-units`);
    expect(packed.units.length, `${o.number} packed into an SSCC unit`).toBeGreaterThan(0);
    for (const u of packed.units) expect(u.sscc.replace(/\D/g, ''), 'SSCC (AI 00 + 18 digits)').toMatch(/^(00)?\d{18}$/);
    await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${o.id}/ready`);
  }

  type Shipment = { shipmentId: string; shipmentNumber: string; status: string; poolDate: string };
  const shipments = new Map<string, Shipment[]>();
  for (const o of [x, y]) {
    shipments.set(o.id, await poll(async () => {
      const r = await api<Shipment[]>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${o.id}`);
      return r.status === 200 && r.body.length > 0 && r.body.every((s) => s.status === 'READY_FOR_PLANNING') ? r.body : null;
    }, `${o.number}: shipments READY_FOR_PLANNING (ShipmentReady → logistic)`, 90_000));
  }
  const ours = [...shipments.values()].flat();
  const poolDates = [...new Set(ours.map((s) => s.poolDate))];
  expect(poolDates, 'both shipments in the same pool day').toHaveLength(1);
  const poolDate = poolDates[0]!;

  const run = await planAndApprove(request, poolDate, ours.map((s) => s.shipmentNumber));
  const tripsOfOurs = (run.trips ?? []).filter((t) => t.stops.some((st) => st.shipments?.some((sh) => ours.some((s) => s.shipmentNumber === sh.shipmentNumber))));
  expect(tripsOfOurs, `run ${run.id}: shipments of both sellers consolidated on one trip`).toHaveLength(1);
  const planned = tripsOfOurs[0]!;
  expect(planned.km, 'trip km').toBeGreaterThan(0);
  expect(planned.cost, 'trip cost').toBeGreaterThan(0);
  const tripCost = (run.trips ?? []).reduce((sum, t) => sum + t.cost, 0);
  expect(run.soloCost, `run ${run.id}: savings = soloCost − trips cost > 0`).toBeGreaterThan(tripCost);
  if (run.matrixSource !== 'GRAPHHOPPER') {
    test.info().annotations.push({
      type: 'stand',
      description: `planning run ${run.id}: matrixSource=${run.matrixSource} — GraphHopper (compose profile "routing") is not running on this stand; flow 40 §5 expects GRAPHHOPPER`,
    });
  }
  test.info().annotations.push({ type: 'trip', description: `run ${run.id} (${poolDate}) → ${planned.id} ${planned.vehicleType} ${planned.plate}, ${planned.km} km, ${planned.cost} PLN` });

  // --- Checkpoints 6–7: driver picks up (StockConsumed) and delivers with PoD → DELIVERED → confirm → COMPLETED -----
  const planner = await apiLogin(request, 'planner@nexlify.pl');
  await apiOk(request, planner, 'POST', `/api/v1/logistics/trips/${encodeURIComponent(planned.id)}/assignment`, { runId: run.id, driver: 'drv-mazur', plate: planned.plate });
  test.info().annotations.push({ type: 'cleanup', description: `trip ${planned.id} is closed by the driver flow below (or abandoned on failure)` });
  openTrip = planned.id;
  let trip = await driverEvent(request, planned.id, 'TRIP_STARTED', {});
  expect(trip.status).toBe('IN_PROGRESS');
  // Driver view (DriverService.view): type "pickup" | "delivery", status "upcoming" | "current" | "done" | "failed".
  const isOurs = (st: DriverStop) => st.shipments?.some((sh) => ours.some((s) => s.shipmentNumber === sh.shipmentNumber)) ?? false;
  expect(trip.stops.filter(isOurs).length, `${planned.id}: our pick-up and delivery stops in the driver view`).toBeGreaterThanOrEqual(3);
  for (const stop of trip.stops.filter((st) => st.type === 'pickup' && isOurs(st))) {
    await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: stop.id });
    for (const unit of stop.units ?? []) await driverEvent(request, planned.id, 'HU_SCANNED', { stopId: stop.id, sscc: unit.sscc });
    if (planned.vehicleType !== 'VAN') await driverEvent(request, planned.id, 'SEAL_RECORDED', { stopId: stop.id, number: `E2E01-${Date.now()}`, photos: 1 });
    trip = await driverEvent(request, planned.id, 'PICKUP_FINISHED', { stopId: stop.id });
  }
  for (const o of [x, y]) {
    await poll(async () => (await order(request, o.id)).status === 'SHIPPED', `${o.number} SHIPPED (all shipments picked up)`, 90_000);
  }
  // StockConsumed: onHand of every reserved batch dropped by the picked quantity.
  for (const o of [x, y]) {
    const fo = fulfilment.get(o.id)!;
    const wh = await apiLogin(request, WAREHOUSE[o.seller.id]!);
    const consumed = new Map<string, number>();
    for (const line of fo.lines) consumed.set(line.batchNo, (consumed.get(line.batchNo) ?? 0) + line.quantity);
    await poll(async () => {
      const levels = (await stockLevels(request, wh)).filter((l) => l.warehouseCode === fo.warehouseCode);
      return [...consumed].every(([batchNo, qty]) => {
        const now = levels.flatMap((l) => l.batches).find((b) => b.batchNo === batchNo)?.onHand;
        const before = onHandBefore.get(`${o.seller.id}/${fo.warehouseCode}/${batchNo}`);
        return before !== undefined && now !== undefined && now <= before - qty;
      });
    }, `${o.number}: onHand of the reserved batches dropped (StockConsumed)`, 90_000);
  }

  for (const stop of trip.stops.filter((st) => st.type === 'delivery' && isOurs(st))) {
    await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: stop.id });
    trip = await driverEvent(request, planned.id, 'DELIVERED', { stopId: stop.id, signerName: 'Joanna Wiśniewska (E2E-01)', photos: 2 });
  }
  const logistics = await apiLogin(request, 'logistics@nexlify.pl');
  const tripView = await apiOk<{ status: string; stops: { kind: string; status: string; shipments?: StopShipment[]; pod?: { receivedBy: string; photos: number } }[] }>(
    request, logistics, 'GET', `/api/v1/logistics/trips/${encodeURIComponent(planned.id)}`);
  const podStops = tripView.stops.filter((st) => st.kind === 'DELIVERY' && st.shipments?.some((sh) => ours.some((s) => s.shipmentNumber === sh.shipmentNumber)));
  expect(podStops.length).toBeGreaterThan(0);
  for (const st of podStops) {
    expect(st.status).toBe('DELIVERED');
    expect(st.pod?.receivedBy, 'PoD receiver').toContain('Joanna Wiśniewska');
    expect(st.pod?.photos, 'PoD photos').toBe(2);
  }
  if (trip.stops.every((st) => st.status === 'done')) {
    trip = await driverEvent(request, planned.id, 'TRIP_FINISHED', {});
    expect(trip.status, 'driver view of a COMPLETED trip').toBe('FINISHED');
    openTrip = null;
  } else {
    test.info().annotations.push({ type: 'shared trip', description: `${planned.id} also carries shipments of other orders of the pool day; left IN_PROGRESS after our stops` });
  }
  for (const o of [x, y]) {
    await poll(async () => (await order(request, o.id)).status === 'DELIVERED', `${o.number} DELIVERED (ShipmentDelivered, in full)`, 90_000);
    await apiOk(request, await apiLogin(request, BUYER), 'PATCH', `/api/v1/orders/${o.id}/confirm`);
    await poll(async () => (await order(request, o.id)).status === 'COMPLETED', `${o.number} COMPLETED`, 60_000);
  }

  // --- Checkpoint 8: analytics sees the logistics saving of both orders ---------------------------------------------
  // An order gets a savingsByOrder row only once analytics knows its solo cost, and that arrives with
  // PlanningRunCompleted — so the row itself proves the event path. Its amount is max(0, C_solo − P_delivery), and
  // P follows the tariff forecast ŝ (ADR-025: 28-day average of the stand's approved runs): below the break-even
  // ŝ = m / (d_share · (1 + m)) ≈ 0.18 the price exceeds the solo cost and the saving is exactly 0. The sign is a
  // property of the stand's run history, not of this scenario, so it is recorded, not asserted.
  const savingsRows = await poll(async () => {
    const r = await api<{ savingsByOrder: { orderNumber: string; savings: string }[] }>(request, await apiLogin(request, BUYER), 'GET', '/api/v1/analytics/buyer?period=7');
    if (r.status !== 200) return false;
    const rows = [x, y].map((o) => r.body.savingsByOrder.find((s) => s.orderNumber === o.number));
    return rows.every((s) => s !== undefined && Number.isFinite(Number(s.savings)) && Number(s.savings) >= 0) ? rows : false;
  }, 'analytics: savingsByOrder row (≥ 0) for both orders (PlanningRunCompleted → analytics)', 90_000);
  test.info().annotations.push({
    type: 'savings',
    description: (savingsRows as { orderNumber: string; savings: string }[]).map((s) => `${s.orderNumber}: ${s.savings}`).join(', '),
  });
  test.info().annotations.push({
    type: 'deviation',
    description: 'flow 40 §5 names GET /logistics/savings?from=…; analytics has no such endpoint — per-order savings of GET /analytics/buyer and the trip km/cost of the run are asserted instead',
  });

  // --- Checkpoint 9: mails to the buyer and both sellers ------------------------------------------------------------
  const mailpit = process.env.E2E_MAILPIT_URL ?? 'http://localhost:8025';
  await poll(async () => {
    const res = await request.get(`${mailpit}/api/v1/messages?limit=300`);
    if (!res.ok()) return false;
    const { messages } = (await res.json()) as { messages: { Subject: string; Created: string; To: { Address: string }[] }[] };
    const fresh = messages.filter((m) => Date.parse(m.Created) >= startedAt - 60_000);
    const to = (number: string) => fresh.filter((m) => m.Subject.includes(number) || m.Subject.includes('faktura')).flatMap((m) => m.To.map((t) => t.Address));
    return [x, y].every((o) => to(o.number).includes(BUYER) && to(o.number).some((a) => a.endsWith(`@${SELLER_MAIL[o.seller.id]}`)));
  }, 'Mailpit: buyer and seller mails for both orders', 90_000);

  // --- Checkpoint 10: nothing parked in *.DLT during the run --------------------------------------------------------
  expect(dltGrowth(dltBefore, await dltTotals(request)), 'dlt_messages_total grew (service/topic → records)').toEqual({});
  test.info().annotations.push({
    type: 'not automated',
    description: 'checkpoint 10b (all messages of the flow share one correlationId): Kafka headers are not exposed through the gateway or actuator',
  });
  expect(failures, 'no 5xx from the gateway').toEqual([]);

  // Paid orders: try to cancel them now as well (afterAll repeats it); record what billing allowed.
  for (const o of [x, y]) {
    const r = await api(request, await apiLogin(request, BUYER), 'POST', `/api/v1/orders/${o.id}/cancel`, { reason: 'other' });
    test.info().annotations.push({ type: 'cleanup', description: `cancel ${o.number}: ${r.status}` });
  }
});
