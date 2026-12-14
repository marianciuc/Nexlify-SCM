import { expect, test, type APIRequestContext } from '@playwright/test';

import {
  AFTER_RELOAD,
  API,
  BASE,
  api,
  apiOk,
  cancelOrders,
  driverEvent,
  ensureStock,
  payByTransfer,
  poll,
  realBackendOnly,
  retryWhileAtUnpaidLimit,
  session as apiLogin,
  ssoLogin,
  track5xx,
  tripFor,
  type DriverStop,
} from './real-backend-helpers';

/**
 * E2E-05 "warehouse cycle" (vault note 16 §3 ed. 2, flow 48 §E2E-05) + BL-50 batch recall + BL-39 seller scorecard,
 * against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e09-warehouse-cycle.spec.ts
 *
 *  1. PZ with an additional cost (landed cost): Agro-Pol's warehouse operator receives a fresh batch of the ChemPol
 *     degreaser 10 l into POZ1 (a product/warehouse no other spec orders, so FEFO picks this batch for our order only)
 *     with a TRANSPORT cost → the line's unit cost includes the allocated cost (42.00 + 12.00 / 10 = 43.20);
 *  2. buyer order (API quote + checkout, Hurtownia Bałtyk → Katowice, the latest delivery window = its own pool day),
 *     both invoices paid by transfer → IN_PROCESSING;
 *  3. pick list of the order (`GET /inventory/pick-lists/{orderId}`) takes the fresh batch (FEFO: it expires first);
 *     pick → SSCC pack → ready → shipment READY_FOR_PLANNING;
 *  4. planning run of the pool day → approved trip ("slot" = the planned pick-up stop with its window) → driver
 *     assigned → pick-up: arrival, SSCC scans and a seal → `StockConsumed`;
 *  5. WZ and COGS: the batch trace FORWARD shows the order with its WZ number and shipment, the WZ PDF is served, the
 *     order's COGS in the seller's profit report (analytics) = 10 × 43.20 = 432.00;
 *  6. delivery with PoD → DELIVERED → buyer confirms → COMPLETED;
 *  7. BL-39: the seller scorecard (`GET /analytics/seller/scorecard`) has real data and SCR-227 shows exactly it;
 *  8. BL-50: the warehouse supervisor recalls the batch in SCR-304 (DLG-304) → RECALLED, the order is listed as
 *     affected, `BatchRecalled` → in-app notification of the buyer's COMPANY_ADMIN. The recall also keeps the next run's
 *     FEFO choice on its own fresh batch.
 * Every order of the run is cancelled at the end when it did not complete (best effort).
 */
realBackendOnly();

const RUN = Date.now().toString(36).toUpperCase();
const SPEC = 'E2E-05';
const BUYER = 'purchaser@baltyk.pl';
const BUYER_ADMIN = 'admin@baltyk.pl';
const WAREHOUSE = 'warehouse@agropol.pl'; // WAREHOUSE_OPERATOR
const SUPERVISOR = 'supervisor@agropol.pl'; // WAREHOUSE_SUPERVISOR (cost fields, DLG-304)
const SELLER_ADMIN = 'admin@agropol.pl'; // COMPANY_ADMIN (profit 💰, scorecard)
const SELLER_FINANCE = 'finance@agropol.pl';
const OFFER = '30000000-0000-0000-0000-000000000009'; // ChemPol Odtłuszczacz przemysłowy Pro 10 l (Agro-Pol, FEFO, MOQ 2)
const PRODUCT = 'ChemPol Odtłuszczacz przemysłowy Pro 10 l';
const GTIN = '5907712000531';
const WH = 'POZ1'; // nearest Agro-Pol warehouse with this product to Katowice
const LOCATION = '20000000-0000-0000-0000-000000001008'; // Oddział Katowice
const QTY = 10;
const PRICE = '42.00';
const TRANSPORT = '12.00';
const UNIT_COST = '43.20'; // (10 × 42.00 + 12.00) / 10
const BATCH = `E2E05-${RUN}`;
const SCREENS = '../docs/superpowers/w2-screens';

interface Invoice { id: string; number: string; kind: string; gross: string; paid: string; status: string }
interface Order { id: string; number: string; status: string; goodsNet: string; invoices: Invoice[] }
interface BatchView { id: string; batchNo: string; warehouseCode: string; onHand: number; blocked: number; unitCost?: string; status: string; recallReason?: string }

const created: string[] = [];
const completed = new Set<string>();
let openTrip: string | null = null;

const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
const inDays = (days: number) => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date(Date.now() + days * 86_400_000));

async function order(request: APIRequestContext, id: string): Promise<Order> {
  return apiOk<Order>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/orders/${id}`);
}

test.afterAll(async ({ request }) => {
  test.setTimeout(180_000);
  if (openTrip) {
    const trip = openTrip;
    await (async () => {
      let view = await driverEvent(request, trip, 'TRIP_STARTED', {}, 'e2e05');
      for (const stop of view.stops.filter((st) => st.status !== 'done' && st.status !== 'failed')) {
        if (stop.type === 'pickup') {
          await driverEvent(request, trip, 'PICKUP_PARTIAL', { stopId: stop.id, reason: 'NOT_READY', comment: 'E2E-05 cleanup' }, 'e2e05');
          view = await driverEvent(request, trip, 'PICKUP_FINISHED', { stopId: stop.id }, 'e2e05');
        } else {
          view = await driverEvent(request, trip, 'DELIVERY_FAILED', { stopId: stop.id, reason: 'OTHER', comment: 'E2E-05 cleanup' }, 'e2e05');
        }
      }
      await driverEvent(request, trip, 'TRIP_FINISHED', {}, 'e2e05');
    })().catch((e: unknown) => console.warn(`cleanup ${trip}: ${String(e)}`));
  }
  await cancelOrders(request, BUYER, created.filter((id) => !completed.has(id)));
});

test('E2E-05: PZ with landed cost → order → pick list → trip with scan + seal → WZ/COGS → trace → profit; BL-39 scorecard; BL-50 recall', async ({ page, browser, request }) => {
  test.setTimeout(900_000);
  const failures = track5xx(page);

  // --- 0. Stand preconditions -------------------------------------------------------------------------------------
  // Fresh batches of earlier runs that a failed run did not recall would win FEFO over this run's batch: recall them.
  const supervisor = await apiLogin(request, SUPERVISOR);
  const leftovers = (await apiOk<BatchView[]>(request, supervisor, 'GET', '/api/v1/inventory/batches'))
    .filter((b) => b.batchNo.startsWith('E2E05-') && b.status !== 'RECALLED' && b.onHand > 0);
  for (const b of leftovers) {
    await apiOk(request, supervisor, 'POST', `/api/v1/inventory/batches/${b.id}/recall`, { reason: 'E2E-05: leftover of an aborted run' });
  }
  if (leftovers.length) test.info().annotations.push({ type: 'cleanup', description: `recalled ${leftovers.length} leftover E2E05 batch(es)` });
  // POZ1 must stay the nearest warehouse that covers the order (else the Allocator sources SZC1 and the pick list differs).
  const toppedUp = await ensureStock(request, WAREHOUSE, { productName: PRODUCT, warehouseCode: WH, minAvailable: 20, unitPrice: PRICE, spec: SPEC });
  if (toppedUp > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${toppedUp} into ${WH} (precondition)` });
  const scoreBefore = await apiOk<{ ordersInWindow: number }>(request, await apiLogin(request, SELLER_ADMIN), 'GET', '/api/v1/analytics/seller/scorecard');

  // --- 1. PZ with an additional cost → landed unit cost ------------------------------------------------------------
  const wh = await apiLogin(request, WAREHOUSE);
  // Expiry 30 days out: top-up batches of other specs (CP-…) expire ~120 days after their run, so a run a few days
  // later would otherwise lose FEFO to them (seen 2026-12-13 with CP-2612-1209-1733).
  const pz = await apiOk<{ id: string; number: string; status: string; lines: { batchNo: string; allocated?: string; unitCost?: string }[] }>(
    request, wh, 'POST', '/api/v1/inventory/documents', {
      type: 'PZ',
      warehouseCode: WH,
      supplierName: 'ChemPol S.A.',
      supplierDocNo: `FV/E2E05/${RUN}`,
      date: today(),
      note: `${SPEC} ${RUN}: receipt with transport cost`,
      lines: [{ id: 'l1', productName: PRODUCT, gtin: GTIN, batchNo: BATCH, expiresAt: inDays(30), quantity: QTY, price: PRICE, weightKgPerUnit: 10.5 }],
      costs: [{ id: 'c1', kind: 'TRANSPORT', note: `Trans-Bałtyk ${RUN}`, amount: TRANSPORT, key: 'value' }],
    });
  expect(pz.number, 'PZ numbered on posting').toMatch(/^PZ\//);
  expect(pz.status).toBe('POSTED');
  const batches = await apiOk<BatchView[]>(request, supervisor, 'GET', `/api/v1/inventory/batches?warehouse=${WH}`);
  const batch = batches.find((b) => b.batchNo === BATCH)!;
  expect(batch, `batch ${BATCH} created by the PZ`).toBeTruthy();
  expect(batch.onHand).toBe(QTY);
  expect(batch.unitCost, 'landed unit cost = price + allocated transport cost per unit').toBe(UNIT_COST);
  test.info().annotations.push({ type: 'pz', description: `${pz.number}: ${QTY} × ${PRICE} + ${TRANSPORT} transport → unit cost ${batch.unitCost} (batch ${BATCH})` });

  // --- 2. Buyer order (own pool day), paid by transfer ------------------------------------------------------------
  const buyer = await apiLogin(request, BUYER);
  const lines = [{ offerId: OFFER, quantity: QTY }];
  const quote = await apiOk<{ quotes: { quoteId: string; sellerId: string; defaultWindowId: string; windows: { id: string; available: boolean }[] }[] }>(
    request, buyer, 'POST', '/api/v1/checkout/quote', { lines, locationId: LOCATION });
  expect(quote.quotes).toHaveLength(1);
  const q = quote.quotes[0]!;
  // The latest offered window: a pool day the other checkout specs (default / earliest windows) do not plan.
  const window = [...q.windows].filter((w) => w.available).sort((a, b) => (a.id.split('|')[1] ?? '').localeCompare(b.id.split('|')[1] ?? '')).at(-1)?.id ?? q.defaultWindowId;
  const placedRes = await retryWhileAtUnpaidLimit(`checkout of ${SPEC}`, async () => {
    const r = await api(request, buyer, 'POST', '/api/v1/checkout', { locationId: LOCATION, lines, windows: { [q.sellerId]: window }, quoteIds: [q.quoteId], acceptChangedQuote: true });
    return { status: r.status, body: r.text };
  });
  expect(placedRes.status, placedRes.body).toBeLessThan(300);
  const placed = (JSON.parse(placedRes.body) as { orders: { id: string; number: string }[] }).orders[0]!;
  created.push(placed.id);
  const invoiced = await poll(async () => {
    const o = await order(request, placed.id);
    return o.status === 'AWAITING_PAYMENT' && o.invoices.length >= 2 ? o : null;
  }, `${placed.number} reserved and invoiced`, 120_000);
  await payByTransfer(request, invoiced.invoices, SELLER_FINANCE, SPEC);
  await poll(async () => (await order(request, placed.id)).status === 'IN_PROCESSING', `${placed.number} IN_PROCESSING`, 120_000);

  // --- 3. Pick list → pick → pack → ready -------------------------------------------------------------------------
  type PickList = { orderNumber: string; warehouseCode: string; totalQuantity: number; lines: { batchNo: string; batchId: string; quantity: number; fefo: boolean }[] };
  const pickList = await poll(async () => {
    const r = await api<PickList>(request, await apiLogin(request, WAREHOUSE), 'GET', `/api/v1/inventory/pick-lists/${placed.id}`);
    return r.status === 200 ? r.body : null;
  }, `pick list of ${placed.number}`, 60_000);
  expect(pickList.warehouseCode).toBe(WH);
  expect(pickList.totalQuantity).toBe(QTY);
  expect(pickList.lines.map((l) => l.batchNo), 'FEFO: the fresh batch expires first').toEqual([BATCH]);
  expect(pickList.lines[0]!.fefo).toBe(true);

  type Fo = { orderNumber: string; lines: { id: string; quantity: number }[]; units: { sscc: string }[] };
  const fo = await poll(async () => {
    const list = await api<Fo[]>(request, await apiLogin(request, WAREHOUSE), 'GET', '/api/v1/fulfillment/orders');
    return list.status === 200 ? list.body.find((f) => f.orderNumber === placed.number) ?? null : null;
  }, `fulfilment order ${placed.number}`, 60_000);
  for (const line of fo.lines) {
    await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/picks`, { orderId: placed.id, lineId: line.id, quantity: line.quantity });
  }
  const packed = await apiOk<Fo>(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/handling-units`);
  expect(packed.units.length, 'packed into SSCC units').toBeGreaterThan(0);
  await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/ready`);
  const shipment = await poll(async () => {
    const r = await api<{ shipmentId: string; shipmentNumber: string; status: string; poolDate: string }[]>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${placed.id}`);
    return r.status === 200 && r.body.length === 1 && r.body[0]!.status === 'READY_FOR_PLANNING' ? r.body[0]! : null;
  }, `${placed.number}: shipment READY_FOR_PLANNING`, 90_000);

  // --- 4. Planning → trip (slot) → pick-up with SSCC scans and a seal ----------------------------------------------
  const { trip: planned, runId, plannedHere } = await tripFor(request, shipment.poolDate, shipment.shipmentNumber, SPEC);
  const pickupStop = planned.stops.find((st) => st.kind === 'PICKUP' && st.shipments?.some((sh) => sh.shipmentNumber === shipment.shipmentNumber));
  expect(pickupStop, 'planned pick-up stop of our shipment (the loading slot of the trip)').toBeTruthy();
  test.info().annotations.push({ type: 'trip', description: `${planned.id} ${planned.vehicleType} ${planned.plate} (${shipment.poolDate}, run ${runId ?? '?'}${plannedHere ? '' : ', planned by another lane'}); pick-up slot ${pickupStop!.windowFrom ?? '?'}–${pickupStop!.windowTo ?? '?'}, ETA ${pickupStop!.eta ?? '?'}` });
  test.info().annotations.push({ type: 'deviation', description: 'flow 48 "slot": the dock-slot board (/dock-slots/today) only serves today; the pool day is ahead, so the planned pick-up stop window/ETA of the trip is asserted instead' });
  // The driver app serves only trips assigned to the signed-in driver: assign ours (a trip of another lane that is
  // already on the road keeps its crew).
  if (plannedHere || planned.status !== 'IN_PROGRESS') {
    await apiOk(request, await apiLogin(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/trips/${encodeURIComponent(planned.id)}/assignment`, { runId, driver: 'drv-mazur', plate: planned.plate });
  }
  let trip = await driverEvent(request, planned.id, 'TRIP_STARTED', {}, 'e2e05');
  openTrip = planned.id;
  const isOurs = (st: DriverStop) => st.shipments?.some((sh) => sh.shipmentNumber === shipment.shipmentNumber) ?? false;
  const seal = `E2E05-${RUN}`;
  for (const stop of trip.stops.filter((st) => st.type === 'pickup' && isOurs(st))) {
    await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: stop.id }, 'e2e05');
    expect(stop.units?.length, 'units to scan at the pick-up').toBeGreaterThan(0);
    for (const unit of stop.units ?? []) await driverEvent(request, planned.id, 'HU_SCANNED', { stopId: stop.id, sscc: unit.sscc }, 'e2e05');
    const sealed = await driverEvent(request, planned.id, 'SEAL_RECORDED', { stopId: stop.id, number: seal, photos: 1 }, 'e2e05');
    const sealedStop = sealed.stops.find((st) => st.id === stop.id)!;
    expect(sealedStop.units?.every((u) => u.scanned), 'every SSCC scanned').toBe(true);
    expect(sealedStop.seal?.number, 'seal recorded on the pick-up').toBe(seal);
    trip = await driverEvent(request, planned.id, 'PICKUP_FINISHED', { stopId: stop.id }, 'e2e05');
  }
  await poll(async () => (await order(request, placed.id)).status === 'SHIPPED', `${placed.number} SHIPPED`, 90_000);

  // --- 5. WZ + COGS: trace FORWARD, WZ PDF, profit report ----------------------------------------------------------
  type Issue = { orderId: string; orderNo: string; wzNumbers: string[]; shipmentIds: string[]; quantity: number };
  const traced = await poll(async () => {
    const t = await apiOk<{ batch: { onHand: number; issues: Issue[]; receipt: { documentNo: string } } }>(request, await apiLogin(request, SUPERVISOR), 'GET', `/api/v1/inventory/batches/${batch.id}/trace?direction=FORWARD`);
    const issue = t.batch.issues.find((i) => i.orderId === placed.id);
    return issue && issue.shipmentIds.includes(shipment.shipmentId) ? { t, issue } : null;
  }, `trace of ${BATCH}: WZ of ${placed.number} with its shipment (StockConsumed)`, 90_000);
  expect(traced.t.batch.receipt.documentNo).toBe(pz.number);
  expect(traced.issue.quantity).toBe(QTY);
  expect(traced.issue.wzNumbers[0]).toMatch(/^WZ\//);
  const wzNumber = traced.issue.wzNumbers[0]!;
  const pdf = await request.get(`${API}/api/v1/inventory/documents/${encodeURIComponent(wzNumber)}/pdf`, {
    headers: { Authorization: `Bearer ${(await apiLogin(request, SUPERVISOR)).token}`, Accept: 'application/pdf' },
  });
  expect(pdf.status(), `WZ PDF ${wzNumber}`).toBe(200);
  expect((await pdf.body()).subarray(0, 5).toString()).toBe('%PDF-');

  type ProfitRow = { orderId: string; number: string; profit: { revenue: string; cogs: string; commission: string; profit: string } };
  let lastCogs = '—';
  const profitRow = await poll(async () => {
    const r = await api<{ orders: ProfitRow[] }>(request, await apiLogin(request, SELLER_ADMIN), 'GET', '/api/v1/analytics/seller/profit?period=30d');
    const row = r.status === 200 ? r.body.orders.find((o) => o.orderId === placed.id || o.number === placed.number) : undefined;
    lastCogs = row?.profit.cogs ?? lastCogs;
    // Until StockConsumed is projected the row carries the estimate (offer's average cost); then the actual COGS.
    return row && row.profit.cogs === (QTY * Number(UNIT_COST)).toFixed(2) ? row : null;
  }, `profit report of ${placed.number}: actual COGS from StockConsumed (last seen ${lastCogs})`, 120_000).catch((e: unknown) => {
    throw new Error(`${String(e)} — last COGS ${lastCogs}`);
  });
  expect(profitRow.profit.cogs, 'COGS = issued qty × landed unit cost of the batch').toBe((QTY * Number(UNIT_COST)).toFixed(2));
  expect(Math.round(Number(profitRow.profit.revenue) * 100)).toBe(Math.round(Number(invoiced.goodsNet) * 100));
  test.info().annotations.push({ type: 'profit', description: `${placed.number}: revenue ${profitRow.profit.revenue}, COGS ${profitRow.profit.cogs}, commission ${profitRow.profit.commission}, profit ${profitRow.profit.profit}` });

  // --- 6. Delivery with PoD → DELIVERED → COMPLETED ----------------------------------------------------------------
  for (const stop of trip.stops.filter((st) => st.type === 'delivery' && isOurs(st))) {
    await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: stop.id }, 'e2e05');
    trip = await driverEvent(request, planned.id, 'DELIVERED', { stopId: stop.id, signerName: 'Anna Kowalska (E2E-05)', photos: 1 }, 'e2e05');
  }
  if (trip.stops.every((st) => st.status === 'done' || st.status === 'failed')) await driverEvent(request, planned.id, 'TRIP_FINISHED', {}, 'e2e05');
  openTrip = null;
  await poll(async () => (await order(request, placed.id)).status === 'DELIVERED', `${placed.number} DELIVERED`, 90_000);
  await apiOk(request, await apiLogin(request, BUYER), 'PATCH', `/api/v1/orders/${placed.id}/confirm`);
  await poll(async () => (await order(request, placed.id)).status === 'COMPLETED', `${placed.number} COMPLETED`, 60_000);
  completed.add(placed.id);

  // --- 7. BL-39: seller scorecard with real data, SCR-227 shows it -------------------------------------------------
  type Component = { id: string; valuePct: number; weightPct: number; score: number; count: number; total: number; accepted?: number | null };
  type Scorecard = { score: number | null; ordersInWindow: number; windowDays: number; components: Component[]; history: { label: string }[] };
  const card = await poll(async () => {
    const r = await apiOk<Scorecard>(request, await apiLogin(request, SELLER_ADMIN), 'GET', '/api/v1/analytics/seller/scorecard');
    const otif = r.components.find((c) => c.id === 'otif');
    return r.ordersInWindow >= 1 && otif && otif.total >= 1 ? r : null;
  }, 'scorecard of Agro-Pol counts delivered orders', 90_000);
  expect(card.windowDays).toBe(90);
  expect(card.components.map((c) => c.id)).toEqual(['otif', 'disputes', 'cancellations']);
  expect(card.components.reduce((s, c) => s + c.weightPct, 0), 'S_s weights sum to 100').toBe(100);
  expect(card.history).toHaveLength(6);
  test.info().annotations.push({ type: 'scorecard', description: `S_s ${card.score ?? 'NEW'}, ${card.ordersInWindow} orders in ${card.windowDays} d (before this run ${scoreBefore.ordersInWindow}); ${card.components.map((c) => `${c.id} ${c.valuePct}% (${c.count}/${c.total})`).join(', ')}` });

  await ssoLogin(page, SELLER_ADMIN);
  const shown = page.waitForResponse((r) => r.url().endsWith('/api/v1/analytics/seller/scorecard') && r.ok(), { timeout: 60_000 });
  await page.goto('/supplier/scorecard');
  const served = (await (await shown).json()) as Scorecard;
  await expect(page.getByRole('heading', { name: /Ocena sprzedawcy/ })).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(`S_s — ostatnie ${served.windowDays} dni · ${served.ordersInWindow} zamówień`)).toBeVisible();
  const otif = served.components.find((c) => c.id === 'otif')!;
  await expect(page.locator('section[aria-labelledby="score-otif"]')).toContainText(`${otif.count} z ${otif.total} na czas i w komplecie`);
  if (served.score !== null) await expect(page.getByText(new RegExp(`^${served.score} / 100`))).toBeVisible();
  else await expect(page.getByText('NEW · za mało zamówień')).toBeVisible();
  await page.screenshot({ path: `${SCREENS}/e2e09-01-scorecard.png`, fullPage: true });

  // --- 8. BL-50: recall in SCR-304 / DLG-304 → RECALLED, affected order, buyer notified ---------------------------
  // Another user: a fresh browser context (the Keycloak SSO cookie of the seller admin would sign in again).
  const wsv = await browser.newPage({ baseURL: BASE, locale: 'pl-PL' });
  wsv.on('response', (r) => {
    if (r.url().includes(':8090/api/') && r.status() >= 500) failures.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });
  await ssoLogin(wsv, SUPERVISOR);
  await wsv.goto(`/supplier/inventory/batches/${batch.id}`);
  await expect(wsv.getByRole('heading', { name: `Partia ${BATCH}` })).toBeVisible(AFTER_RELOAD);
  await wsv.getByRole('button', { name: 'Wycofaj partię' }).click();
  const dialog = wsv.getByRole('dialog');
  await expect(dialog.getByText(`Wycofanie partii ${BATCH}`)).toBeVisible();
  await expect(dialog.getByText(placed.number).first()).toBeVisible();
  await dialog.getByLabel('Przyczyna wycofania').fill(`Reklamacja jakościowa dostawcy (${SPEC} ${RUN})`);
  const recalled = wsv.waitForResponse((r) => r.request().method() === 'POST' && r.url().endsWith(`/batches/${batch.id}/recall`));
  await dialog.getByRole('button', { name: 'Wycofaj i powiadom' }).click();
  const recallRes = await recalled;
  expect(recallRes.status(), await recallRes.text()).toBe(200);
  const recall = (await recallRes.json()) as { status: string; affectedOrders: { orderId: string; issuedQty: number }[]; affectedBuyerCompanyIds: string[] };
  expect(recall.status).toBe('RECALLED');
  expect(recall.affectedOrders.find((o) => o.orderId === placed.id)?.issuedQty).toBe(QTY);
  expect(recall.affectedBuyerCompanyIds).toContain((await apiLogin(request, BUYER)).companyId);
  await expect(wsv.locator('[data-state="RECALLED"]')).toContainText('Partia wycofana', AFTER_RELOAD);
  await wsv.screenshot({ path: `${SCREENS}/e2e09-02-batch-recalled.png`, fullPage: true });

  const after = await apiOk<BatchView>(request, await apiLogin(request, SUPERVISOR), 'GET', `/api/v1/inventory/batches/${batch.id}`);
  expect(after.status).toBe('RECALLED');
  expect(after.recallReason).toContain(RUN);
  const again = await api<{ code: string }>(request, await apiLogin(request, SUPERVISOR), 'POST', `/api/v1/inventory/batches/${batch.id}/recall`, { reason: 'again' });
  expect(again.status).toBe(409);
  expect(again.body.code).toBe('BATCH_ALREADY_RECALLED');
  const operatorRecall = await api(request, await apiLogin(request, WAREHOUSE), 'POST', `/api/v1/inventory/batches/${batch.id}/recall`, { reason: 'operator' });
  expect(operatorRecall.status, 'WAREHOUSE_OPERATOR may not recall (DLG-304: WSV / OWN)').toBe(403);

  type Notification = { title: string; message: string; timestamp: string };
  const note = await poll(async () => {
    const r = await api<{ content: Notification[] }>(request, await apiLogin(request, BUYER_ADMIN), 'GET', '/api/v1/notifications?size=50');
    return r.status === 200 ? r.body.content.find((n) => n.title.includes(BATCH)) ?? null : null;
  }, `in-app notification "batch-recall" for ${BUYER_ADMIN} (BatchRecalled → notification)`, 90_000);
  expect(note.message).toContain('Reklamacja jakościowa dostawcy');
  console.log(`E2E-05 recall: ${BATCH} RECALLED, affected ${recall.affectedOrders.length} order(s), buyer notified: "${note.title}"`);

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
