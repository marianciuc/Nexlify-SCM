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
  gotoSettled,
  poll,
  realBackendOnly,
  retryWhileAtUnpaidLimit,
  session,
  ssoLogin,
  track5xx,
} from './real-backend-helpers';

/**
 * E2E-17 "partner fleet" (WS-6, spec §11.4 steps 1-11), against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e17-partner-fleet.spec.ts
 *
 * One partner firm (the Mega-Trade seed: transport@, kierowca1@, sales@, warehouse@megatrade.pl; vehicles KR …, depot
 * KRK, 50 km zone) and the platform fleet side by side:
 *   A (1-2)  partner → platform isolation: the fleet shows only KR vehicles, a foreign key is the same 404 as a missing
 *            one, platform-only endpoints are 403 FLEET_ACCESS_DENIED, a platform plate may be used by the partner (201/200)
 *            and is retired again;
 *   C (4-5)  "Dostawa własna" on the market: Baltyk's "Sklep Krakow" is quoted with the seller's transport, the order is
 *            paid like E2E-01 and has a GOODS invoice only;
 *   B (3)    a direct sale (ZS) delivered by the seller's own fleet: confirm → REQUESTED, WZ posted → READY. It runs after C
 *            because both shipments must share one pool day (the day of the market window);
 *   D (6-8)  the partner's pool holds both DW/ shipments (column "Źródło" from `kind`), run → approve → trip TW-…,
 *            kierowca1 drives both stops with PoD photos, orders DELIVERED;
 *   E (9-11) platform → partner isolation, the savings report does not count the partner run, a company without TRANSPORT
 *            gets 402, the partner's change history names transport@megatrade.pl; no 5xx, no *.DLT growth.
 * `E17_RUN` only labels the run in notes. Screenshots: docs/superpowers/w2-screens/ws6-e2e17-NN-<name>.png.
 */
realBackendOnly();

const RUN = (process.env.E17_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const MANAGER = 'transport@megatrade.pl';
const DRIVER = 'kierowca1@megatrade.pl';
const SALES = 'sales@megatrade.pl';
const SELLER_WAREHOUSE = 'warehouse@megatrade.pl';
const PLANNER = 'planner@nexlify.pl';
const BUYER = 'purchaser@baltyk.pl';
const NO_TRANSPORT_ADMIN = 'admin@agropol.pl';
const DELIVERY_POINT = 'Sklep Kraków';
const MARKET_PRODUCT = 'Folia stretch 23 µm, 450 mm, 2,2 kg'; // Mega-Trade only, warehouse KRK1
const DIRECT_SKU = 'TP-48-66'; // packing tape of the seed ZS/2026/12/0001
const CUSTOMER_NIP = '6762410107'; // Sklep Krakowski Hurt (seed V918)
const ZONE_RE = /^KR /;
/** 1x1 PNG, valid signature (the server checks the magic bytes). */
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');

const plusDays = (iso: string, days: number) => new Date(Date.parse(`${iso}T12:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);

interface Vehicle { id: string; plate: string; typeCode: string; depot: string; status: string }
interface Depot { code: string }
interface StopShipment { orderNumber: string; shipmentNumber: string }
interface Trip { id: string; runId?: string | null; status: string; plate: string; stops: { kind: string; status?: string; shipments?: StopShipment[]; pod?: { photos: number; receivedBy?: string } }[] }
interface PlanningRun { id: string; date: string; status: string; createdAt?: string; trips?: Trip[] }
interface DriverStop { id: string; type: string; status: string; shipments?: StopShipment[]; units?: { sscc: string }[] }
interface DriverTrip { id: string; number: string; status: string; stops: DriverStop[] }
interface Invoice { id: string; kind: string; gross: string; paid: string; status: string }
interface Order {
  id: string;
  number: string;
  status: string;
  deliveryNet: string;
  goodsNet: string;
  totalGross: string;
  paidGross: string;
  delivery?: { mode: string; carrierName: string | null };
  invoices: Invoice[];
}
interface PickLine { id: string; quantity: number }
interface FulfilmentOrder { id: string; orderNumber: string; lines: PickLine[]; units: { sscc: string }[] }
interface ShipmentRow { shipmentId: string; shipmentNumber: string; status: string; poolDate: string }
interface SalesOrder {
  id: string;
  number: string | null;
  status: string;
  delivery?: { mode: string; status: string; shipmentNumber: string | null; date: string | null };
}
interface DocDraft {
  id: string;
  type: string;
  warehouseCode: string;
  date: string;
  supplierName?: string;
  supplierDocNo?: string;
  note?: string;
  lines: { id?: string; productId?: string; productName?: string; shortName?: string; gtin?: string; unit?: string; batchNo?: string; expiresAt?: string | null; quantity: number; price?: string; orderLineId?: string }[];
}
interface Audit { action: string; actorEmail: string | null; entityType: string }
interface SavingsReport { runs: unknown[] }

const created: string[] = [];
const retired: { slug: string }[] = [];
let openTrip: string | null = null;
let failures5xx: string[] = [];
let dltBefore: Record<string, number> = {};

// shared state of the serial run
let platform: { plates: string[]; vehicleSlug: string; tripNumber: string; runId: string; podStopId: string | null; podOrderId: string | null } | null = null;
let partnerPlates: string[] = [];
let partnerVehicleSlug = '';
let market: { order: Order; shipment: ShipmentRow; quotePrice: string } | null = null;
let direct: { order: SalesOrder; shipmentNumber: string; date: string } | null = null;
let planned: { runId: string; trip: Trip; stops: DriverStop[] } | null = null;
let savingsRunsBefore = -1;

const cents = (v: string) => Math.round(Number(v) * 100);

async function driverEvent(request: APIRequestContext, tripNumber: string, type: string, payload: Record<string, unknown>): Promise<DriverTrip> {
  const driver = await session(request, DRIVER);
  const r = await apiOk<{ trip: DriverTrip }>(request, driver, 'POST', `/api/v1/logistics/driver/trips/${encodeURIComponent(tripNumber)}/events`, {
    id: `e17-${type}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    tripId: tripNumber,
    payload,
  });
  return r.trip;
}

async function abandonTrip(request: APIRequestContext, tripNumber: string): Promise<void> {
  let trip = await driverEvent(request, tripNumber, 'TRIP_STARTED', {});
  for (const stop of trip.stops.filter((st) => st.status !== 'done' && st.status !== 'failed')) {
    if (stop.type === 'pickup') {
      await driverEvent(request, tripNumber, 'PICKUP_PARTIAL', { stopId: stop.id, reason: 'NOT_READY', comment: 'E2E-17 cleanup' });
      trip = await driverEvent(request, tripNumber, 'PICKUP_FINISHED', { stopId: stop.id });
    } else {
      trip = await driverEvent(request, tripNumber, 'DELIVERY_FAILED', { stopId: stop.id, reason: 'OTHER', comment: 'E2E-17 cleanup' });
    }
  }
  await driverEvent(request, tripNumber, 'TRIP_FINISHED', {});
}

test.afterAll(async ({ request }) => {
  test.setTimeout(180_000);
  for (const v of retired.splice(0)) {
    const m = await session(request, MANAGER).catch(() => null);
    if (m) await api(request, m, 'POST', `/api/v1/logistics/vehicles/${encodeURIComponent(v.slug)}/retire`).catch(() => undefined);
  }
  if (openTrip) await abandonTrip(request, openTrip).catch((e: unknown) => console.warn(`abandon ${openTrip}: ${String(e)}`));
  await cancelOrders(request, BUYER, created);
});

async function addToCart(page: Page, product: string): Promise<void> {
  await page.getByRole('button', { name: `Dodaj do koszyka — ${product}` }).click({ timeout: 60_000 });
  await page.getByRole('dialog').getByRole('button', { name: 'Dodaj do koszyka', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
}

async function orderOf(request: APIRequestContext, id: string): Promise<Order> {
  return apiOk<Order>(request, await session(request, BUYER), 'GET', `/api/v1/orders/${id}`);
}

/** Seller-side stock document flow: "Wydaj" → WZ draft → post (the operator may issue and post). Returns when READY. */
async function issueAndPostWz(request: APIRequestContext, orderId: string): Promise<void> {
  const wh = await session(request, SELLER_WAREHOUSE);
  const { documentId } = await apiOk<{ documentId: string }>(request, wh, 'POST', `/api/v1/inventory/sales-orders/${orderId}/issue`);
  const draft = await apiOk<DocDraft>(request, wh, 'GET', `/api/v1/inventory/documents/${documentId}`);
  await apiOk(request, wh, 'POST', '/api/v1/inventory/documents', {
    id: draft.id,
    type: draft.type,
    warehouseCode: draft.warehouseCode,
    date: draft.date,
    supplierName: draft.supplierName,
    supplierDocNo: draft.supplierDocNo,
    note: draft.note,
    costs: [],
    lines: draft.lines.map((l) => ({
      id: l.id,
      productId: l.productId,
      productName: l.productName,
      shortName: l.shortName,
      gtin: l.gtin,
      unit: l.unit,
      batchNo: l.batchNo,
      expiresAt: l.expiresAt ?? undefined,
      quantity: l.quantity,
      price: l.price,
      orderLineId: l.orderLineId,
    })),
  });
}

/** A confirmed direct sale of 2 packs to the Kraków customer, delivered by the seller's fleet on `date`. */
async function directSale(request: APIRequestContext, date: string): Promise<{ order: SalesOrder; shipmentNumber: string }> {
  const sales = await session(request, SALES);
  const warehouses = await apiOk<{ id: string; code: string }[]>(request, sales, 'GET', '/api/v1/warehouses');
  const krk1 = warehouses.find((w) => w.code === 'KRK1');
  expect(krk1, 'warehouse KRK1 of the partner').toBeTruthy();
  const products = await apiOk<{ content: { id: string; sku: string; name: string }[] }>(request, sales, 'GET', `/api/v1/inventory/products?q=${DIRECT_SKU}&size=20`);
  const product = products.content.find((p) => p.sku === DIRECT_SKU);
  expect(product, `product ${DIRECT_SKU}`).toBeTruthy();
  await ensureStock(request, SELLER_WAREHOUSE, { productName: product!.name, warehouseCode: 'KRK1', minAvailable: 20, unitPrice: '1.50', spec: 'E2E-17' });
  const customers = await apiOk<{ content: { id: string; nip: string | null }[] }>(request, sales, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
  const customer = customers.content.find((c) => c.nip === CUSTOMER_NIP);
  expect(customer, 'the seeded Krakow customer').toBeTruthy();
  const fixture = { street: 'ul. Floriańska 18', postalCode: '31-019', city: 'Kraków' };
  const located = await api<{ lat?: number; lng?: number; lon?: number }[] | { lat: number; lng?: number; lon?: number }>(
    request, sales, 'GET', `/api/v1/geo/geocode?city=${encodeURIComponent(fixture.city)}`
  );
  const g = Array.isArray(located.body) ? located.body[0] : located.body;
  const lat = typeof g?.lat === 'number' ? g.lat : 50.0647;
  const lng = typeof g?.lng === 'number' ? g.lng : typeof g?.lon === 'number' ? g.lon : 19.945;
  const draft = await apiOk<SalesOrder & { id: string }>(request, sales, 'POST', '/api/v1/inventory/sales-orders', {
    counterpartyId: customer!.id,
    warehouseId: krk1!.id,
    customerRef: `E17-${RUN}`,
    lines: [{ productId: product!.id, quantity: 2, netPrice: 2.9 }],
    delivery: { mode: 'OWN_FLEET', ...fixture, lat, lng, date, windowFrom: '08:00:00', windowTo: '16:00:00', note: `E2E-17 ${RUN}` },
  });
  const confirmed = await apiOk<SalesOrder>(request, sales, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
  expect(confirmed.status).toBe('CONFIRMED');
  expect(confirmed.delivery?.status, 'delivery requested after confirm').toBe('REQUESTED');
  await issueAndPostWz(request, draft.id);
  const ready = await poll(async () => {
    const o = await apiOk<SalesOrder>(request, await session(request, SALES), 'GET', `/api/v1/inventory/sales-orders/${draft.id}`);
    return o.delivery?.status === 'READY' && o.delivery.shipmentNumber ? o : null;
  }, `sales order ${confirmed.number}: delivery READY with a DW/ shipment`, 90_000);
  return { order: ready, shipmentNumber: ready.delivery!.shipmentNumber! };
}

// ------------------------------------------------------------------------------------------------------------------

test.describe('E2E-17 partner fleet (WS-6)', () => {
  test.setTimeout(300_000);
  test.use({ actionTimeout: 20_000 });

  test('A1 partner fleet: banner, only KR vehicles, no platform plate', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    dltBefore = await dltTotals(request);

    const planner = await session(request, PLANNER);
    const platformVehicles = await apiOk<Vehicle[]>(request, planner, 'GET', '/api/v1/logistics/vehicles');
    const platformTrips = await apiOk<Trip[]>(request, planner, 'GET', '/api/v1/logistics/trips');
    const platformRuns = await apiOk<PlanningRun[]>(request, planner, 'GET', '/api/v1/logistics/planning/runs');
    expect(platformVehicles.length, 'platform fleet is seeded').toBeGreaterThan(0);

    const manager = await session(request, MANAGER);
    const vehicles = await apiOk<Vehicle[]>(request, manager, 'GET', '/api/v1/logistics/vehicles');
    partnerPlates = vehicles.map((v) => v.plate);
    partnerVehicleSlug = vehicles[0]!.id;
    expect(vehicles.length, 'Mega-Trade fleet').toBeGreaterThanOrEqual(2);
    for (const plate of partnerPlates) expect(plate, 'partner plate').toMatch(ZONE_RE);
    const platformPlates = platformVehicles.map((v) => v.plate);
    expect(platformPlates.filter((p) => partnerPlates.includes(p)), 'no plate in both fleets').toEqual([]);

    // a platform stop id / order of a delivered platform shipment, for the PoD denials
    let podStopId: string | null = null;
    let podOrderId: string | null = null;
    const buyer = await session(request, BUYER);
    const list = await apiOk<{ id: string }[] | { content: { id: string }[] }>(request, buyer, 'GET', '/api/v1/orders?role=buyer');
    for (const o of (Array.isArray(list) ? list : list.content).slice(0, 40)) {
      const photos = await api<{ stopId: string }[]>(request, buyer, 'GET', `/api/v1/logistics/orders/${o.id}/pod/photos`);
      if (photos.status === 200 && photos.body.length > 0) {
        podStopId = photos.body[0]!.stopId;
        podOrderId = o.id;
        break;
      }
    }
    platform = {
      plates: platformPlates,
      vehicleSlug: platformVehicles[0]!.id,
      tripNumber: platformTrips[0]?.id ?? '',
      runId: platformRuns[0]?.id ?? '',
      podStopId,
      podOrderId,
    };
    const savings = await apiOk<SavingsReport>(request, planner, 'GET', '/api/v1/analytics/logistics/savings?from=2026-01-01&to=2027-12-31');
    savingsRunsBefore = savings.runs.length;

    await ssoLogin(page, MANAGER);
    await gotoSettled(page, '/transport/fleet');
    await expect(page.getByText('Transport własny — Mega-Trade').first()).toBeVisible(AFTER_RELOAD);
    for (const plate of partnerPlates) await expect(page.getByText(plate, { exact: false }).first()).toBeVisible();
    const body = (await page.locator('body').innerText()) ?? '';
    for (const plate of platformPlates) expect(body, `platform plate ${plate} must not appear`).not.toContain(plate);
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-01-fleet.png`, fullPage: true });
  });

  test('A2 partner API: foreign keys are 404, platform functions 403, a platform plate may be reused and is retired', async ({ request }) => {
    expect(platform, 'A1 ran').toBeTruthy();
    const manager = await session(request, MANAGER);
    const missing = await api<{ code?: string; message?: string }>(request, manager, 'GET', '/api/v1/logistics/vehicles/veh-does-not-exist-17');
    expect(missing.status).toBe(404);
    const foreignVehicle = await api<{ code?: string; message?: string }>(request, manager, 'GET', `/api/v1/logistics/vehicles/${encodeURIComponent(platform!.vehicleSlug)}`);
    expect(foreignVehicle.status, `platform vehicle ${platform!.vehicleSlug}: ${foreignVehicle.text}`).toBe(404);
    expect(foreignVehicle.body.code, 'same code as a missing vehicle').toBe(missing.body.code);
    if (platform!.tripNumber) {
      const r = await api(request, manager, 'GET', `/api/v1/logistics/trips/${encodeURIComponent(platform!.tripNumber)}`);
      expect(r.status, `platform trip ${platform!.tripNumber}`).toBe(404);
    }
    if (platform!.runId) {
      const r = await api(request, manager, 'GET', `/api/v1/logistics/planning/runs/${encodeURIComponent(platform!.runId)}`);
      expect(r.status, `platform run ${platform!.runId}`).toBe(404);
    }
    expect(platform!.podStopId, 'a platform stop with PoD photos exists on the stand (E2E-07 leaves one)').toBeTruthy();
    const podStop = await api<{ code?: string }>(request, manager, 'GET', `/api/v1/logistics/stops/${platform!.podStopId}/pod/photos`);
    expect(podStop.status).toBe(403);
    expect(podStop.body.code).toBe('POD_ACCESS_DENIED');
    expect((await api(request, manager, 'GET', `/api/v1/logistics/orders/${platform!.podOrderId}/pod/photos`)).status).toBe(403);
    for (const path of ['/api/v1/logistics/pool/transfers', '/api/v1/logistics/dock-board', '/api/v1/logistics/shipments/at-risk', '/api/v1/logistics/planning/settings']) {
      const r = await api<{ code?: string }>(request, manager, 'GET', path);
      expect(r.status, `${path} → ${r.text.slice(0, 200)}`).toBe(403);
      expect(r.body.code, path).toBe('FLEET_ACCESS_DENIED');
    }

    // the platform's plate is free for the partner (a different fleet): created, then retired
    const own = await apiOk<Vehicle[]>(request, manager, 'GET', '/api/v1/logistics/vehicles');
    const depots = await apiOk<Depot[]>(request, manager, 'GET', '/api/v1/logistics/depots');
    const reused = await api<Vehicle>(request, manager, 'POST', '/api/v1/logistics/vehicles', {
      plate: platform!.plates[0],
      typeCode: own[0]!.typeCode,
      depot: own[0]!.depot || depots[0]!.code,
    });
    expect([200, 201], `POST vehicle with a platform plate → ${reused.text}`).toContain(reused.status);
    retired.push({ slug: reused.body.id });
    const gone = await api<Vehicle>(request, manager, 'POST', `/api/v1/logistics/vehicles/${encodeURIComponent(reused.body.id)}/retire`);
    expect(gone.status, gone.text).toBeLessThan(300);
    retired.splice(0);
  });

  test('C4-5 market: "Sklep Kraków" is quoted with the seller transport, order paid, GOODS invoice only', async ({ page, request }) => {
    test.setTimeout(480_000);
    failures5xx = failures5xx.concat(track5xx(page));
    const received = await ensureStock(request, SELLER_WAREHOUSE, { productName: MARKET_PRODUCT, warehouseCode: 'KRK1', minAvailable: 100, unitPrice: '12.80', spec: 'E2E-17' });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${MARKET_PRODUCT} into KRK1 (precondition)` });

    await ssoLogin(page, BUYER);
    await page.goto('/buyer/catalog');
    await addToCart(page, MARKET_PRODUCT);
    await page.goto('/buyer/cart');
    await expect(page.getByText(/1 pozycj\w+ od 1 sprzedawc/)).toBeVisible(AFTER_RELOAD);
    type Quote = { quotes: { sellerName: string; price: string; delivery?: { mode: string; carrierName?: string | null }; windows: { id: string; available: boolean }[] }[] };
    const quotes = new Map<string, Quote>();
    let quotedLocation = '';
    const locationOf = (req: Request) => String((req.postDataJSON() as { locationId?: string } | null)?.locationId ?? '');
    const isQuote = (req: Request) => req.method() === 'POST' && /\/api\/v1\/checkout\/quote$/.test(req.url());
    page.on('request', (req) => {
      if (isQuote(req)) quotedLocation = locationOf(req);
    });
    page.on('response', (r) => {
      if (!isQuote(r.request()) || !r.ok()) return;
      const location = locationOf(r.request());
      void r.json().then((b: Quote) => quotes.set(location, b)).catch(() => undefined);
    });
    await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
    await page.locator('#scr105-location').click({ timeout: 60_000 });
    await page.getByRole('option', { name: new RegExp(`^${DELIVERY_POINT}`) }).click();
    await expect(page.locator('#scr105-location')).toContainText(DELIVERY_POINT);
    await expect(page.getByText('Transport sprzedawcy (Mega-Trade)').first()).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('button', { name: 'Złóż zamówienia' })).toBeEnabled({ timeout: 60_000 });
    const quote = await poll(async () => {
      const q = quotes.get(quotedLocation);
      return q && q.quotes.length === 1 ? q : null;
    }, 'checkout quote of "Sklep Kraków"', 30_000);
    const seller = quote.quotes[0]!;
    expect(seller.delivery?.mode, 'carrier of the quote').toBe('SELLER');
    // formula of the seed zone: 60.00 + 2.20 per km inside 50 km
    expect(Number(seller.price), `quote price ${seller.price} = 60.00 + 2.20 × km (0..50 km)`).toBeGreaterThanOrEqual(60);
    expect(Number(seller.price)).toBeLessThanOrEqual(170);
    const w = seller.windows.find((x) => x.available && x.id.endsWith('|12')) ?? seller.windows.find((x) => x.available);
    expect(w, 'an available delivery window').toBeTruthy();
    const radio = page.locator(`button[role=radio][value="${w!.id}"]`);
    await radio.click();
    await expect(radio).toHaveAttribute('aria-checked', 'true');
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-03-checkout.png`, fullPage: true });

    const placedRes = await retryWhileAtUnpaidLimit('checkout of E2E-17', async () => {
      const placed = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/v1\/checkout$/.test(r.url()));
      await page.getByRole('button', { name: 'Złóż zamówienia' }).click();
      const res = await placed;
      return { status: res.status(), body: await res.text() };
    });
    expect(placedRes.status, placedRes.body).toBeLessThan(300);
    const placedBody = JSON.parse(placedRes.body) as { orders: { id: string; number: string }[] };
    expect(placedBody.orders).toHaveLength(1);
    created.push(placedBody.orders[0]!.id);
    await page.waitForURL(/\/buyer\/checkout\/done\?group=/, { timeout: 30_000 });
    const groupUrl = page.url();

    const placed = await poll(async () => {
      const o = await orderOf(request, placedBody.orders[0]!.id);
      return o.status === 'AWAITING_PAYMENT' && o.invoices.length >= 1 ? o : null;
    }, 'order reserved and invoiced', 90_000);
    expect(placed.delivery?.mode, 'order carries the seller transport').toBe('SELLER');
    expect(placed.delivery?.carrierName).toContain('Mega-Trade');
    expect(cents(placed.deliveryNet), 'delivery price = quote price').toBe(cents(seller.price));
    // 5: only the seller's GOODS invoice (with the delivery line), no TRANSPORT invoice of the platform
    expect(placed.invoices.map((i) => i.kind), 'invoices of the order').toEqual(['GOODS']);
    expect(cents(placed.invoices[0]!.gross), 'GOODS gross = order total (delivery included)').toBe(cents(placed.totalGross));

    await page.goto(groupUrl);
    await page.getByRole('button', { name: 'Opłać teraz' }).click({ timeout: 60_000 });
    await page.getByRole('dialog').getByRole('button', { name: 'Przejdź do płatności' }).click();
    await page.waitForURL(/\/buyer\/payments\/stripe/, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Zapłać' }).click();
    await page.waitForURL(/\/buyer\/payments\/return/, { timeout: 30_000 });
    await expect(page.getByText('Płatność przyjęta', { exact: true })).toBeVisible({ timeout: 45_000 });
    await poll(async () => (await orderOf(request, placed.id)).status === 'IN_PROCESSING', `${placed.number} IN_PROCESSING`, 90_000);

    // the seller's warehouse picks, packs and releases; the shipment is carried by Mega-Trade
    const wh = await session(request, SELLER_WAREHOUSE);
    const fo = await poll(async () => {
      const list = await api<FulfilmentOrder[]>(request, wh, 'GET', '/api/v1/fulfillment/orders');
      return list.status === 200 ? list.body.find((f) => f.orderNumber === placed.number) ?? null : null;
    }, `fulfilment order ${placed.number}`, 60_000);
    for (const line of fo.lines) await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/picks`, { orderId: placed.id, lineId: line.id, quantity: line.quantity });
    const packed = await apiOk<FulfilmentOrder>(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/handling-units`);
    expect(packed.units.length).toBeGreaterThan(0);
    await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placed.id}/ready`);
    const shipments = await poll(async () => {
      const r = await api<ShipmentRow[]>(request, await session(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${placed.id}`);
      return r.status === 200 && r.body.length > 0 && r.body.every((s) => s.status === 'READY_FOR_PLANNING') ? r.body : null;
    }, `${placed.number}: shipment READY_FOR_PLANNING`, 90_000);
    expect(shipments).toHaveLength(1);
    expect(shipments[0]!.shipmentNumber, 'seller-carried shipment of the partner sequence').toMatch(/^DW\//);
    market = { order: placed, shipment: shipments[0]!, quotePrice: seller.price };
  });

  test('B3 direct sale: own fleet, REQUESTED → READY on the pool day of the market order', async ({ page, request }) => {
    test.setTimeout(360_000);
    failures5xx = failures5xx.concat(track5xx(page));
    expect(market, 'C ran').toBeTruthy();
    const date = market!.shipment.poolDate;
    const made = await directSale(request, date);
    direct = { order: made.order, shipmentNumber: made.shipmentNumber, date };
    expect(made.shipmentNumber).toMatch(/^DW\//);

    await ssoLogin(page, SALES);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${made.order.id}`);
    await expect(page.getByRole('heading', { name: made.order.number! }).first()).toBeVisible(AFTER_RELOAD);
    const content = page.getByRole('main').last();
    await expect(content.getByText('Dostawa własnym transportem').first()).toBeVisible();
    await expect(content.getByText('Gotowa do planowania').first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-02-sales-order.png`, fullPage: true });
  });

  test('D6 planner: pool of both DW/ shipments, run, approve, TW-… trip, kierowca1 assigned; the second run is too soon', async ({ page, request }) => {
    test.setTimeout(420_000);
    failures5xx = failures5xx.concat(track5xx(page));
    expect(market && direct, 'B and C ran').toBeTruthy();
    const poolDate = market!.shipment.poolDate;
    expect(direct!.date, 'both shipments on one pool day').toBe(poolDate);

    // a direct sale one day later keeps a non-empty pool, so the "Uruchom planowanie" button is enabled for the cooldown check
    const tooSoonDay = plusDays(poolDate, 1);
    const second = await directSale(request, tooSoonDay);
    test.info().annotations.push({ type: 'stand', description: `ZS ${second.order.number} (${second.shipmentNumber}) stays in the pool of ${tooSoonDay} for the PLANNING_RUN_TOO_SOON check` });

    const manager = await session(request, MANAGER);
    const runs = await apiOk<PlanningRun[]>(request, manager, 'GET', '/api/v1/logistics/planning/runs');
    const lastAt = runs.map((r) => Date.parse(r.createdAt ?? '')).filter((n) => !Number.isNaN(n)).sort((a, b) => b - a)[0];
    if (lastAt !== undefined && Date.now() < lastAt + 125_000) {
      test.info().annotations.push({ type: 'cooldown', description: 'an earlier run of this fleet is younger than 2 minutes: waiting for nextAllowedAt' });
      await new Promise((r) => setTimeout(r, lastAt + 125_000 - Date.now()));
    }

    await ssoLogin(page, MANAGER);
    await gotoSettled(page, `/transport/planner?date=${poolDate}`);
    for (const [number, label] of [
      [market!.shipment.shipmentNumber, new RegExp(`Rynek ${market!.order.number.replace(/\//g, '\\/')}`)],
      [direct!.shipmentNumber, /Sprzedaż ZS\//],
    ] as const) {
      const row = page.getByRole('row', { name: new RegExp(number.replace(/\//g, '\\/')) });
      await expect(row, `pool row ${number}`).toBeVisible(AFTER_RELOAD);
      await expect(row.getByText(label), `column Źródło of ${number} comes from kind`).toBeVisible();
    }
    await page.getByRole('button', { name: 'Uruchom planowanie' }).click();
    await expect(page.getByRole('heading', { name: /^Wynik planowania #\d+$/, level: 1 })).toBeVisible({ timeout: 30_000 });
    await expect(page.getByRole('button', { name: 'Zatwierdź plan' })).toBeVisible({ timeout: 150_000 });
    const runId = /\/runs\/([^/?#]+)/.exec(page.url())![1]!;
    const proposed = await apiOk<PlanningRun>(request, manager, 'GET', `/api/v1/logistics/planning/runs/${runId}`);
    expect(proposed.status).toBe('PROPOSED');
    const plates = (proposed.trips ?? []).map((t) => t.plate);
    expect(plates.length).toBeGreaterThan(0);
    for (const p of plates) expect(partnerPlates, 'proposal on a partner vehicle').toContain(p);
    const has = (t: Trip, n: string) => t.stops.some((st) => st.shipments?.some((sh) => sh.shipmentNumber === n));
    expect((proposed.trips ?? []).some((t) => has(t, market!.shipment.shipmentNumber)), 'market shipment planned').toBe(true);
    expect((proposed.trips ?? []).some((t) => has(t, direct!.shipmentNumber)), 'direct shipment planned').toBe(true);
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-04-run.png`, fullPage: true });
    await page.getByRole('button', { name: 'Zatwierdź plan' }).click();
    await page.getByRole('dialog', { name: /^Zatwierdzić plan #\d+\?$/ }).getByRole('button', { name: 'Zatwierdź', exact: true }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Plan zatwierdzony' })).toBeVisible({ timeout: 30_000 });

    const trips = await poll(async () => {
      const list = await apiOk<Trip[]>(request, manager, 'GET', '/api/v1/logistics/trips');
      const ours = list.filter((t) => has(t, market!.shipment.shipmentNumber) || has(t, direct!.shipmentNumber));
      return ours.length > 0 ? ours : null;
    }, 'approved trips of the partner run', 60_000);
    const trip = trips[0]!;
    expect(trip.id, 'partner trip number').toMatch(/^TW-/);
    const drivers = await apiOk<{ id: string; email: string }[]>(request, manager, 'GET', '/api/v1/logistics/drivers');
    const kierowca = drivers.find((d) => d.email === DRIVER);
    expect(kierowca, 'kierowca1 is a fleet driver').toBeTruthy();
    await apiOk(request, manager, 'POST', `/api/v1/logistics/trips/${encodeURIComponent(trip.id)}/assignment`, { runId, driver: kierowca!.id, plate: trip.plate });
    openTrip = trip.id;
    planned = { runId, trip, stops: [] };

    // the cooldown: the second run on another day is held back with the Polish copy of PLANNING_RUN_TOO_SOON
    const immediate = await api<{ code?: string; nextAllowedAt?: string }>(request, manager, 'POST', '/api/v1/logistics/planning/runs', { date: tooSoonDay });
    expect(immediate.status, immediate.text).toBe(409);
    expect(immediate.body.code).toBe('PLANNING_RUN_TOO_SOON');
    await gotoSettled(page, `/transport/planner?date=${tooSoonDay}`);
    const run = page.getByRole('button', { name: 'Uruchom planowanie' });
    await expect(run).toBeEnabled({ timeout: 30_000 });
    await run.click();
    await expect(page.getByText('Planowanie zostało uruchomione przed chwilą').first()).toBeVisible({ timeout: 20_000 });
    await expect(page.getByTestId('run-too-soon-hint')).toBeVisible();
  });

  test('D7-8 driver: kierowca1 drives TW-… (load, deliver both stops, PoD photos); orders DELIVERED with PoD', async ({ page, request }) => {
    test.setTimeout(420_000);
    failures5xx = failures5xx.concat(track5xx(page));
    expect(planned && market && direct, 'D6 ran').toBeTruthy();
    const tripNumber = planned!.trip.id;
    const ours = (st: DriverStop) => st.shipments?.some((sh) => [market!.shipment.shipmentNumber, direct!.shipmentNumber].includes(sh.shipmentNumber)) ?? false;

    await ssoLogin(page, DRIVER);
    await gotoSettled(page, '/driver/today');
    await expect(page.getByText(tripNumber).first()).toBeVisible(AFTER_RELOAD);

    let trip = await driverEvent(request, tripNumber, 'TRIP_STARTED', {});
    expect(trip.status).toBe('IN_PROGRESS');
    expect(trip.stops.filter(ours).length, 'our pick-up and two delivery stops').toBeGreaterThanOrEqual(3);
    for (const stop of trip.stops.filter((st) => st.type === 'pickup' && ours(st))) {
      await driverEvent(request, tripNumber, 'STOP_ARRIVED', { stopId: stop.id });
      for (const unit of stop.units ?? []) await driverEvent(request, tripNumber, 'HU_SCANNED', { stopId: stop.id, sscc: unit.sscc });
      trip = await driverEvent(request, tripNumber, 'PICKUP_FINISHED', { stopId: stop.id });
    }
    await page.reload();
    await expect(page.getByText(tripNumber).first()).toBeVisible(AFTER_RELOAD);
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-05-driver.png`, fullPage: true });

    const driver = await session(request, DRIVER);
    const deliveries = trip.stops.filter((st) => st.type === 'delivery' && ours(st));
    expect(deliveries.length, 'two delivery stops (market + direct)').toBeGreaterThanOrEqual(2);
    for (const stop of deliveries) {
      await driverEvent(request, tripNumber, 'STOP_ARRIVED', { stopId: stop.id });
      const up = await request.post(`${API}/api/v1/logistics/driver/stops/${stop.id}/pod/photos`, {
        headers: { Authorization: `Bearer ${driver.token}` },
        multipart: { file: { name: `pod-${RUN}.png`, mimeType: 'image/png', buffer: PNG } },
        timeout: 60_000,
      });
      expect(up.status(), `PoD upload ${stop.id}: ${await up.text()}`).toBeLessThan(300);
      trip = await driverEvent(request, tripNumber, 'DELIVERED', { stopId: stop.id, signerName: `Odbiorca E17 ${RUN}`, photos: 1 });
    }
    planned!.stops = deliveries;
    if (trip.stops.every((st) => st.status === 'done' || st.status === 'failed')) {
      trip = await driverEvent(request, tripNumber, 'TRIP_FINISHED', {});
      expect(trip.status).toBe('FINISHED');
    }
    openTrip = null;

    // 8: the market order and the direct sale are delivered, PoD opens for the parties
    await poll(async () => (await orderOf(request, market!.order.id)).status === 'DELIVERED', `${market!.order.number} DELIVERED`, 90_000);
    const pod = await apiOk<{ stopId: string; photos: { id: string; url: string }[] }[]>(request, await session(request, BUYER), 'GET', `/api/v1/logistics/orders/${market!.order.id}/pod/photos`);
    expect(pod.flatMap((s) => s.photos).length, 'buyer sees the PoD photo').toBeGreaterThan(0);
    const file = await request.get(`${API}${pod.flatMap((s) => s.photos)[0]!.url}`, { headers: { Authorization: `Bearer ${(await session(request, BUYER)).token}` } });
    expect(file.status(), 'PoD photo downloads').toBe(200);
    await apiOk(request, await session(request, BUYER), 'PATCH', `/api/v1/orders/${market!.order.id}/confirm`);

    const sold = await poll(async () => {
      const o = await apiOk<SalesOrder>(request, await session(request, SALES), 'GET', `/api/v1/inventory/sales-orders/${direct!.order.id}`);
      return o.delivery?.status === 'DELIVERED' ? o : null;
    }, `${direct!.order.number} delivery DELIVERED`, 90_000);
    expect(sold.delivery?.status).toBe('DELIVERED');
    const directStop = deliveries.find((st) => st.shipments?.some((sh) => sh.shipmentNumber === direct!.shipmentNumber))!;
    const directPod = await apiOk<{ id: string }[]>(request, await session(request, SALES), 'GET', `/api/v1/logistics/stops/${directStop.id}/pod/photos`);
    expect(directPod.length, 'the seller sees the PoD of the direct sale').toBeGreaterThan(0);

    await ssoLogin(page, BUYER);
    await page.goto(`/buyer/orders/${market!.order.id}`);
    await page.getByRole('tab', { name: 'Dostawa' }).click(AFTER_RELOAD);
    await expect(page.getByTestId('pod-photo-gallery').locator('img[data-pod-photo-id]').first()).toBeVisible(AFTER_RELOAD);
  });

  test('E9 platform planner sees nothing of the partner; the savings report is unchanged', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    expect(planned && direct && market, 'D ran').toBeTruthy();
    const planner = await session(request, PLANNER);
    const partnerNumbers = [market!.shipment.shipmentNumber, direct!.shipmentNumber, planned!.trip.id];

    await ssoLogin(page, PLANNER);
    await gotoSettled(page, '/logistics/fleet');
    await expect(page.getByText('Panel logistyki platformy').first()).toBeVisible(AFTER_RELOAD);
    const absent = async (path: string, forbidden: string[]) => {
      await gotoSettled(page, path);
      await expect(page.getByRole('main').last()).toBeVisible(AFTER_RELOAD);
      await page.waitForLoadState('networkidle').catch(() => undefined);
      const text = await page.locator('body').innerText();
      for (const f of forbidden) expect(text, `${path} must not show ${f}`).not.toContain(f);
    };
    await absent('/logistics/fleet', partnerPlates);
    await absent('/logistics/pool', [...partnerNumbers, 'DW/']);
    await absent('/logistics/routes', ['TW-', ...partnerPlates]);
    await absent('/logistics/map', partnerPlates);
    await gotoSettled(page, '/logistics/fleet');
    await page.screenshot({ path: `${SCREENS}/ws6-e2e17-06-platform.png`, fullPage: true });

    const key404 = [
      `/api/v1/logistics/vehicles/${encodeURIComponent(partnerVehicleSlug)}`,
      `/api/v1/logistics/trips/${encodeURIComponent(planned!.trip.id)}`,
      `/api/v1/logistics/planning/runs/${encodeURIComponent(planned!.runId)}`,
    ];
    for (const p of key404) expect((await api(request, planner, 'GET', p)).status, p).toBe(404);
    const dwPod = await api<{ code?: string }>(request, planner, 'GET', `/api/v1/logistics/stops/${planned!.stops[0]!.id}/pod/photos`);
    expect(dwPod.status, 'PoD of a DW/ stop').toBe(403);
    expect(dwPod.body.code).toBe('POD_ACCESS_DENIED');
    const trips = await apiOk<Trip[]>(request, planner, 'GET', '/api/v1/logistics/trips');
    expect(trips.filter((t) => t.id.startsWith('TW-')), 'no partner trip in the platform list').toEqual([]);

    const after = await apiOk<SavingsReport>(request, planner, 'GET', '/api/v1/analytics/logistics/savings?from=2026-01-01&to=2027-12-31');
    expect(after.runs.length, 'savings report counts only platform runs: unchanged by the partner run').toBe(savingsRunsBefore);
  });

  test('E10 a company without TRANSPORT: no menu entry, 402 on the fleet API', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    await ssoLogin(page, NO_TRANSPORT_ADMIN);
    await expect(page.getByRole('main').last()).toBeVisible(AFTER_RELOAD);
    expect(await page.getByText('Transport', { exact: true }).count(), 'no "Transport" entry in the shell').toBe(0);
    const admin = await session(request, NO_TRANSPORT_ADMIN);
    const r = await api<{ code?: string }>(request, admin, 'GET', '/api/v1/logistics/vehicles');
    expect(r.status, r.text).toBe(402);
    expect(r.body.code).toBe('MODULE_NOT_ENABLED');
  });

  test('E11 history of changes names transport@megatrade.pl; no 5xx, nothing in *.DLT', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const manager = await session(request, MANAGER);
    const entries = await apiOk<Audit[]>(request, manager, 'GET', '/api/v1/logistics/audit?limit=300');
    for (const action of ['RUN_APPROVED', 'TRIP_ASSIGNED']) {
      const hit = entries.find((e) => e.action === action && e.actorEmail === MANAGER);
      expect(hit, `${action} by ${MANAGER} in the history`).toBeTruthy();
    }
    await ssoLogin(page, MANAGER);
    await gotoSettled(page, '/transport/history');
    await expect(page.getByRole('heading', { name: 'Historia zmian' }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText(MANAGER).first()).toBeVisible();

    expect(dltGrowth(dltBefore, await dltTotals(request)), 'dlt_messages_total grew (service/topic → records)').toEqual({});
    expect(failures5xx, 'no 5xx from the gateway').toEqual([]);
  });
});
