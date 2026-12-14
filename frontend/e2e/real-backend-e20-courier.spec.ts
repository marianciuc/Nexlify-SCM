import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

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
 * E2E-20 "courier delivery" (WS-7), against the REAL backend (the default carrier is the Fake / test carrier):
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e20-courier.spec.ts
 *
 *   A  Mega-Trade market sale with "dostawa własna" (buyer purchaser@baltyk.pl, "Sklep Kraków"): the order is paid and
 *      packed until its DW/ shipment is READY_FOR_PLANNING. The seller's fleet manager opens the transport pool and sends
 *      that shipment by courier ("Wyślij kurierem": Paczkomat KRA010, size B, 1,5 kg): the parcel page goes CREATED →
 *      LABEL_READY with a tracking number, the label downloads as a PDF, the shipment leaves the planning pool, the
 *      simulation panel moves the parcel IN_TRANSIT → DELIVERED, the order becomes DELIVERED and the buyer's order page
 *      shows "Przesyłka kurierska" with "Doręczona" and the tracking number.
 *   B  A direct sale (no fleet involved) is sent by courier from the sales order screen: panel "Kurier" → "Wyślij
 *      kurierem" → service "Kurier" with an address → label PDF.
 *   C  Gating and isolation: a company without COURIERS has no menu entry and gets 402 on POST /shipments; a foreign
 *      company reads neither the parcel nor its label; the buyer has no access to the label; no 5xx, no *.DLT growth.
 *
 * `E20_RUN` only labels the run in references. Screenshots: docs/superpowers/w2-screens/ws7-e2e20-NN-<name>.png.
 */
realBackendOnly();

const RUN = (process.env.E20_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const MANAGER = 'transport@megatrade.pl';
const SALES = 'sales@megatrade.pl';
const SELLER_WAREHOUSE = 'warehouse@megatrade.pl';
const PLANNER = 'planner@nexlify.pl';
const BUYER = 'purchaser@baltyk.pl';
const NO_COURIERS_ADMIN = 'admin@agropol.pl';
const DELIVERY_POINT = 'Sklep Kraków';
const MARKET_PRODUCT = 'Folia stretch 23 µm, 450 mm, 2,2 kg'; // Mega-Trade only, warehouse KRK1
const DIRECT_SKU = 'TP-48-66'; // packing tape of the seed ZS/2026/12/0001
const CUSTOMER_NIP = '6762410107'; // Sklep Krakowski Hurt (seed V918)
const LOCKER = 'KRA010';
const PDF_MAGIC = '%PDF-';

interface Invoice { id: string; kind: string; gross: string; paid: string; status: string }
interface Order {
  id: string;
  number: string;
  status: string;
  deliveryNet: string;
  invoices: Invoice[];
  delivery?: { mode: string; carrierName: string | null };
}
interface FulfilmentOrder { id: string; orderNumber: string; lines: { id: string; quantity: number }[]; units: { sscc: string }[] }
interface ShipmentRow { shipmentId: string; shipmentNumber: string; status: string; poolDate: string }
interface PoolRow { id: string; number: string; status: string; kind?: string }
interface SalesOrder { id: string; number: string | null; status: string }
interface Parcel {
  id: string;
  number: string;
  status: string;
  provider: string;
  service: string;
  parcelSize: string;
  weightKg: number;
  lockerCode: string | null;
  address: string | null;
  trackingNumber: string | null;
  labelAvailable: boolean;
  orderId: string | null;
  shipmentId: string | null;
  sourceType: string;
  sourceNumber: string | null;
  reference: string | null;
  timeline: { status: string }[] | null;
}
interface OrderParcel { id: string; status: string; trackingNumber: string | null; timeline: { status: string }[]; receiverName?: unknown; labelAvailable?: unknown }

const created: string[] = [];
let failures5xx: string[] = [];
let dltBefore: Record<string, number> = {};

// shared state of the serial run
let market: { order: Order; shipment: ShipmentRow } | null = null;
let poolParcel: Parcel | null = null;
let directParcel: { parcel: Parcel; order: SalesOrder } | null = null;

const escapeRe = (s: string) => s.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&');

test.afterAll(async ({ request }) => {
  test.setTimeout(120_000);
  await cancelOrders(request, BUYER, created);
});

async function orderOf(request: APIRequestContext, id: string): Promise<Order> {
  return apiOk<Order>(request, await session(request, BUYER), 'GET', `/api/v1/orders/${id}`);
}

async function parcelOf(request: APIRequestContext, id: string, who = MANAGER): Promise<Parcel> {
  return apiOk<Parcel>(request, await session(request, who), 'GET', `/api/v1/logistics/courier/shipments/${id}`);
}

async function addToCart(page: Page, product: string): Promise<void> {
  await page.getByRole('button', { name: `Dodaj do koszyka — ${product}` }).click({ timeout: 60_000 });
  await page.getByRole('dialog').getByRole('button', { name: 'Dodaj do koszyka', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
}

/** The form of "Nowa przesyłka kurierska": receiver, parcel and (for a locker) its code. */
async function fillParcelForm(
  page: Page,
  form: { service: 'Paczkomat' | 'Kurier'; size: 'A' | 'B' | 'C'; weight: string; first: string; last: string; email: string; phone: string; locker?: string; address?: { street: string; building: string; postCode: string; city: string }; reference: string }
): Promise<void> {
  const dialog = page.getByRole('dialog', { name: 'Nowa przesyłka kurierska' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('radio', { name: form.service, exact: true }).click();
  await dialog.getByRole('radio', { name: new RegExp(`^${form.size} ·`) }).click();
  await dialog.getByLabel('Waga').fill(form.weight);
  await dialog.getByLabel('Imię').fill(form.first);
  await dialog.getByLabel('Nazwisko').fill(form.last);
  await dialog.getByLabel('E-mail').fill(form.email);
  await dialog.getByLabel('Telefon').fill(form.phone);
  if (form.service === 'Paczkomat') {
    await dialog.getByLabel('Kod paczkomatu').fill(form.locker!);
  } else {
    await dialog.getByLabel('Ulica').fill(form.address!.street);
    await dialog.getByLabel('Numer budynku').fill(form.address!.building);
    await dialog.getByLabel('Kod pocztowy').fill(form.address!.postCode);
    await dialog.getByLabel('Miejscowość').fill(form.address!.city);
  }
  await dialog.getByLabel('Numer referencyjny').fill(form.reference);
}

/** Waits for the parcel page to leave CREATED: status "Etykieta gotowa" and a tracking number. */
async function waitForLabelReady(page: Page): Promise<void> {
  await expect(page.getByTestId('courier-tracking')).not.toHaveText('Jeszcze nie nadano', { timeout: 90_000 });
  await expect(page.getByTestId('courier-tracking')).toHaveText(/\S{6,}/);
  await expect(page.getByText('Etykieta gotowa', { exact: true }).first()).toBeVisible({ timeout: 30_000 });
}

/** Clicks "Pobierz etykietę (PDF)": the response is a PDF (Content-Type and magic) and the browser saves it as a file. */
async function downloadLabel(page: Page): Promise<void> {
  const [download, response] = await Promise.all([
    page.waitForEvent('download', { timeout: 60_000 }),
    page.waitForResponse((r) => /\/api\/v1\/logistics\/courier\/shipments\/[^/]+\/label\?format=pdf$/.test(r.url()), { timeout: 60_000 }),
    page.getByRole('button', { name: 'Pobierz etykietę (PDF)' }).click(),
  ]);
  expect(response.status(), 'label download').toBe(200);
  expect(response.headers()['content-type'], 'label Content-Type').toContain('application/pdf');
  expect(download.suggestedFilename(), 'saved file').toMatch(/\.pdf$/i);
  const stream = await download.createReadStream();
  const chunks: Buffer[] = [];
  for await (const chunk of stream) chunks.push(chunk as Buffer);
  expect(Buffer.concat(chunks).subarray(0, PDF_MAGIC.length).toString('latin1'), 'saved file starts with %PDF-').toBe(PDF_MAGIC);
}

async function pageParcelId(page: Page): Promise<string> {
  await page.waitForURL(/\/supplier\/couriers\/[0-9a-f-]{36}$/, { timeout: 60_000 });
  return /\/supplier\/couriers\/([0-9a-f-]{36})$/.exec(page.url())![1]!;
}

// ------------------------------------------------------------------------------------------------------------------

test.describe('E2E-20 courier delivery (WS-7)', () => {
  test.setTimeout(300_000);
  test.use({ actionTimeout: 20_000 });

  test('A1 market order with seller delivery is paid, packed and READY_FOR_PLANNING (DW/…)', async ({ page, request }) => {
    test.setTimeout(480_000);
    failures5xx = failures5xx.concat(track5xx(page));
    dltBefore = await dltTotals(request);
    const received = await ensureStock(request, SELLER_WAREHOUSE, { productName: MARKET_PRODUCT, warehouseCode: 'KRK1', minAvailable: 100, unitPrice: '12.80', spec: 'E2E-20' });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${MARKET_PRODUCT} into KRK1 (precondition)` });

    await ssoLogin(page, BUYER);
    await page.goto('/buyer/catalog');
    await addToCart(page, MARKET_PRODUCT);
    await page.goto('/buyer/cart');
    await expect(page.getByText(/1 pozycj\w+ od 1 sprzedawc/)).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
    await page.locator('#scr105-location').click({ timeout: 60_000 });
    await page.getByRole('option', { name: new RegExp(`^${DELIVERY_POINT}`) }).click();
    await expect(page.locator('#scr105-location')).toContainText(DELIVERY_POINT);
    await expect(page.getByText(/Transport sprzedawcy \(Mega-Trade/).first()).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('button', { name: 'Złóż zamówienia' })).toBeEnabled({ timeout: 60_000 });
    // a delivery window: the first available one of the seller's transport
    const radio = page.locator('button[role=radio]').first();
    if (await radio.isVisible().catch(() => false)) {
      await radio.click();
      await expect(radio).toHaveAttribute('aria-checked', 'true');
    }

    const placedRes = await retryWhileAtUnpaidLimit('checkout of E2E-20', async () => {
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

    await page.goto(groupUrl);
    await page.getByRole('button', { name: 'Opłać teraz' }).click({ timeout: 60_000 });
    await page.getByRole('dialog').getByRole('button', { name: 'Przejdź do płatności' }).click();
    await page.waitForURL(/\/buyer\/payments\/stripe/, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Zapłać' }).click();
    await page.waitForURL(/\/buyer\/payments\/return/, { timeout: 30_000 });
    await expect(page.getByText('Płatność przyjęta', { exact: true })).toBeVisible({ timeout: 45_000 });
    await poll(async () => (await orderOf(request, placed.id)).status === 'IN_PROCESSING', `${placed.number} IN_PROCESSING`, 90_000);

    // the seller's warehouse picks, packs and releases; the shipment is carried by Mega-Trade (DW/…)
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
    market = { order: placed, shipment: shipments[0]! };
  });

  test('A2 pool → "Wyślij kurierem": Paczkomat KRA010, size B, 1,5 kg; CREATED → LABEL_READY, label PDF, shipment leaves the pool', async ({ page, request }) => {
    test.setTimeout(360_000);
    failures5xx = failures5xx.concat(track5xx(page));
    expect(market, 'A1 ran').toBeTruthy();
    const number = market!.shipment.shipmentNumber;

    await ssoLogin(page, MANAGER);
    await gotoSettled(page, '/transport/pool');
    const row = page.getByRole('row', { name: new RegExp(escapeRe(number)) });
    await expect(row.first()).toBeVisible(AFTER_RELOAD);
    await row.first().getByRole('button', { name: 'Akcje wiersza' }).click();
    await page.getByRole('menuitem', { name: 'Wyślij kurierem' }).click();

    const dialog = page.getByRole('dialog', { name: 'Nowa przesyłka kurierska' });
    await expect(dialog.getByTestId('courier-source-fixed')).toContainText(number);
    // the carrier and the price of a label are named before anything is created
    await expect(dialog.getByText(/Przewoźnik: .+\. Pierwsze pobranie etykiety kosztuje/)).toBeVisible();
    await fillParcelForm(page, {
      service: 'Paczkomat',
      size: 'B',
      weight: '1,5',
      first: 'Ewa',
      last: `Kurierska ${RUN}`,
      email: `ewa.${RUN.toLowerCase()}@example.pl`,
      phone: '+48 600 100 200',
      locker: LOCKER,
      reference: `E20-${RUN}-POOL`,
    });
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-01-pool-form.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Utwórz przesyłkę' }).click();

    const parcelId = await pageParcelId(page);
    await expect(page.getByTestId('courier-label-price')).toContainText(/Pierwsze pobranie etykiety: .+ netto/);
    await waitForLabelReady(page);
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-02-label-ready.png`, fullPage: true });

    const parcel = await poll(async () => {
      const p = await parcelOf(request, parcelId);
      return p.status === 'LABEL_READY' ? p : null;
    }, 'parcel LABEL_READY', 60_000);
    expect(parcel).toMatchObject({ service: 'LOCKER', parcelSize: 'B', weightKg: 1.5, lockerCode: LOCKER, sourceType: 'ORDER', orderId: market!.order.id, shipmentId: market!.shipment.shipmentId, labelAvailable: true });
    expect(parcel.trackingNumber, 'tracking number').toBeTruthy();
    expect(parcel.timeline?.map((e) => e.status), 'timeline starts at CREATED').toEqual(expect.arrayContaining(['CREATED', 'LABEL_READY']));
    await expect(page.getByTestId('courier-tracking')).toHaveText(parcel.trackingNumber!);

    // the label: PDF in the browser and the same through the API (Content-Type + magic)
    await downloadLabel(page);
    const label = await request.get(`${API}/api/v1/logistics/courier/shipments/${parcelId}/label?format=pdf`, { headers: { Authorization: `Bearer ${(await session(request, MANAGER)).token}` } });
    expect(label.status()).toBe(200);
    expect(label.headers()['content-type']).toContain('application/pdf');
    expect((await label.body()).subarray(0, PDF_MAGIC.length).toString('latin1')).toBe(PDF_MAGIC);
    poolParcel = parcel;

    // the shipment left the planning pool: PLANNED for the parties, not READY_FOR_PLANNING for the fleet, never seen by the platform
    const shipment = await poll(async () => {
      const r = await api<ShipmentRow[]>(request, await session(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${market!.order.id}`);
      return r.status === 200 && r.body[0] && r.body[0].status !== 'READY_FOR_PLANNING' ? r.body[0] : null;
    }, 'shipment no longer READY_FOR_PLANNING', 60_000);
    expect(shipment.status).toBe('PLANNED');
    const manager = await session(request, MANAGER);
    const partnerPool = await apiOk<PoolRow[]>(request, manager, 'GET', `/api/v1/logistics/planning/pool?date=${shipment.poolDate}`);
    expect(partnerPool.filter((r) => r.number === number && r.status === 'READY_FOR_PLANNING'), 'partner planning pool').toEqual([]);
    const planner = await session(request, PLANNER);
    const platformPool = await apiOk<PoolRow[]>(request, planner, 'GET', `/api/v1/logistics/planning/pool?date=${shipment.poolDate}`);
    expect(platformPool.map((r) => r.number), 'platform planner pool').not.toContain(number);
    const platformList = await apiOk<PoolRow[]>(request, planner, 'GET', '/api/v1/logistics/pool');
    expect(platformList.map((r) => r.number), 'platform pool list').not.toContain(number);

    // the parcel is listed for the order, and a second parcel for the same shipment is refused
    const byOrder = await apiOk<Parcel[]>(request, manager, 'GET', `/api/v1/logistics/courier/shipments?orderId=${market!.order.id}`);
    expect(byOrder.map((p) => p.id)).toContain(parcelId);
    const again = await api<{ code?: string }>(request, manager, 'POST', '/api/v1/logistics/courier/shipments', {
      sourceType: 'ORDER',
      shipmentId: market!.shipment.shipmentId,
      service: 'LOCKER',
      parcelSize: 'A',
      weightGrams: 500,
      receiver: { firstName: 'Ewa', lastName: 'Druga', email: 'ewa@example.pl', phone: '600100200' },
      lockerCode: LOCKER,
    });
    expect([409, 422], `second parcel → ${again.text}`).toContain(again.status);
    expect(['COURIER_ALREADY_EXISTS', 'COURIER_SOURCE_INVALID']).toContain(again.body.code);
  });

  test('A3 simulation panel: IN_TRANSIT, DELIVERED; the order becomes DELIVERED', async ({ page, request }) => {
    test.setTimeout(240_000);
    failures5xx = failures5xx.concat(track5xx(page));
    expect(poolParcel && market, 'A2 ran').toBeTruthy();

    await ssoLogin(page, MANAGER);
    await gotoSettled(page, `/supplier/couriers/${poolParcel!.id}`);
    const panel = page.getByTestId('courier-simulation');
    await expect(panel.getByText('Symulacja przewoźnika (tryb testowy)')).toBeVisible(AFTER_RELOAD);
    await panel.getByRole('button', { name: 'Symuluj: W drodze' }).click();
    await expect(page.getByText('W drodze', { exact: true }).first()).toBeVisible({ timeout: 30_000 });
    await poll(async () => (await parcelOf(request, poolParcel!.id)).status === 'IN_TRANSIT', 'parcel IN_TRANSIT', 30_000);
    await panel.getByRole('button', { name: 'Symuluj: Doręczona' }).click();
    await expect(page.getByText('Doręczona', { exact: true }).first()).toBeVisible({ timeout: 30_000 });
    await poll(async () => (await parcelOf(request, poolParcel!.id)).status === 'DELIVERED', 'parcel DELIVERED', 30_000);
    // a delivered parcel is final: nothing left to simulate or cancel
    await expect(panel.getByText('Z tego statusu nie ma dalszych kroków.')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Anuluj przesyłkę' })).toHaveCount(0);
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-03-delivered.png`, fullPage: true });

    await poll(async () => (await orderOf(request, market!.order.id)).status === 'DELIVERED', `${market!.order.number} DELIVERED`, 120_000);
    const shipments = await apiOk<ShipmentRow[]>(request, await session(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${market!.order.id}`);
    expect(shipments[0]!.status).toBe('DELIVERED');
  });

  test('A4 buyer UI: "Przesyłka kurierska" with "Doręczona" and the tracking number', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    expect(poolParcel && market, 'A2 ran').toBeTruthy();
    const buyer = await session(request, BUYER);
    const parcels = await apiOk<OrderParcel[]>(request, buyer, 'GET', `/api/v1/logistics/courier/orders/${market!.order.id}`);
    expect(parcels).toHaveLength(1);
    expect(parcels[0]!.status).toBe('DELIVERED');
    expect(parcels[0]!.trackingNumber).toBe(poolParcel!.trackingNumber);
    // the buyer's view carries neither receiver data nor the label
    expect(parcels[0]).not.toHaveProperty('receiverName');
    expect(parcels[0]).not.toHaveProperty('labelAvailable');

    await ssoLogin(page, BUYER);
    await page.goto(`/buyer/orders/${market!.order.id}`);
    await page.getByRole('tab', { name: 'Dostawa' }).click(AFTER_RELOAD);
    const panel = page.getByTestId('buyer-parcels');
    await expect(panel.getByRole('heading', { name: 'Przesyłka kurierska' })).toBeVisible(AFTER_RELOAD);
    await expect(panel.getByText('Doręczona', { exact: true }).first()).toBeVisible();
    await expect(panel.getByTestId('buyer-parcel-tracking')).toHaveText(poolParcel!.trackingNumber!);
    await expect(panel.getByTestId('buyer-parcel-timeline').getByRole('listitem')).not.toHaveCount(0);
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-04-buyer-panel.png`, fullPage: true });
  });

  test('B direct sale: "Wyślij kurierem" from the sales order, service Kurier with an address, label PDF', async ({ page, request }) => {
    test.setTimeout(360_000);
    failures5xx = failures5xx.concat(track5xx(page));
    const sales = await session(request, SALES);
    const warehouses = await apiOk<{ id: string; code: string }[]>(request, sales, 'GET', '/api/v1/warehouses');
    const krk1 = warehouses.find((w) => w.code === 'KRK1');
    expect(krk1, 'warehouse KRK1 of the seller').toBeTruthy();
    const products = await apiOk<{ content: { id: string; sku: string; name: string }[] }>(request, sales, 'GET', `/api/v1/inventory/products?q=${DIRECT_SKU}&size=20`);
    const product = products.content.find((p) => p.sku === DIRECT_SKU);
    expect(product, `product ${DIRECT_SKU}`).toBeTruthy();
    await ensureStock(request, SELLER_WAREHOUSE, { productName: product!.name, warehouseCode: 'KRK1', minAvailable: 20, unitPrice: '1.50', spec: 'E2E-20' });
    const customers = await apiOk<{ content: { id: string; nip: string | null }[] }>(request, sales, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
    const customer = customers.content.find((c) => c.nip === CUSTOMER_NIP);
    expect(customer, 'the seeded Krakow customer').toBeTruthy();
    // pickup sale: no own-fleet delivery, so neither the pool nor the partner planner has anything to do with it
    const draft = await apiOk<SalesOrder>(request, sales, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer!.id,
      warehouseId: krk1!.id,
      customerRef: `E20-${RUN}`,
      lines: [{ productId: product!.id, quantity: 2, netPrice: 2.9 }],
    });
    const confirmed = await apiOk<SalesOrder>(request, sales, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    expect(confirmed.status).toBe('CONFIRMED');

    await ssoLogin(page, SALES);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${draft.id}`);
    await expect(page.getByRole('heading', { name: confirmed.number! }).first()).toBeVisible(AFTER_RELOAD);
    const panel = page.getByTestId('order-courier-panel');
    await expect(panel.getByRole('heading', { name: 'Kurier' })).toBeVisible();
    await expect(panel.getByText('Do tego zamówienia nie wysłano jeszcze żadnej paczki.')).toBeVisible();
    await panel.getByRole('button', { name: 'Wyślij kurierem' }).click();

    const dialog = page.getByRole('dialog', { name: 'Nowa przesyłka kurierska' });
    await expect(dialog.getByTestId('courier-source-fixed')).toHaveText(`Zamówienie sprzedaży ${confirmed.number}`);
    await fillParcelForm(page, {
      service: 'Kurier',
      size: 'C',
      weight: '12',
      first: 'Jan',
      last: `Kowalski ${RUN}`,
      email: `jan.${RUN.toLowerCase()}@example.pl`,
      phone: '500200300',
      address: { street: 'Floriańska', building: '18', postCode: '31-019', city: 'Kraków' },
      reference: `E20-${RUN}-SALE`,
    });
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-05-sales-order-form.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Utwórz przesyłkę' }).click();

    const parcelId = await pageParcelId(page);
    await waitForLabelReady(page);
    const parcel = await parcelOf(request, parcelId, SALES);
    expect(parcel).toMatchObject({ service: 'COURIER', parcelSize: 'C', weightKg: 12, lockerCode: null, sourceType: 'SALES_ORDER', sourceNumber: confirmed.number, status: 'LABEL_READY', shipmentId: null });
    expect(parcel.address).toContain('Floriańska 18');
    expect(parcel.address).toContain('31-019 Kraków');
    await downloadLabel(page);
    directParcel = { parcel, order: confirmed };
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-06-direct-label.png`, fullPage: true });

    // no fleet involvement: the parcel is tied to the sales order only
    const listed = await apiOk<Parcel[]>(request, sales, 'GET', `/api/v1/logistics/courier/shipments?salesOrderId=${draft.id}`);
    expect(listed.map((p) => p.id)).toEqual([parcelId]);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${draft.id}`);
    const list = page.getByTestId('order-courier-list');
    await expect(list.getByRole('link', { name: parcel.number })).toBeVisible(AFTER_RELOAD);
    await expect(list.getByText('Etykieta gotowa')).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-07-sales-order-panel.png`, fullPage: true });
  });

  test('C isolation and gating: no COURIERS → no menu entry and 402; foreign company and buyer cannot read the parcel or its label', async ({ page, request, browser }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    expect(poolParcel && directParcel, 'A and B ran').toBeTruthy();

    // a company without the module: no "Kurierzy" entry, 402 on create
    await ssoLogin(page, NO_COURIERS_ADMIN);
    await expect(page.getByRole('main').last()).toBeVisible(AFTER_RELOAD);
    await page.waitForLoadState('networkidle').catch(() => undefined);
    expect(await page.getByRole('link', { name: 'Kurierzy' }).count(), 'no "Kurierzy" entry in the shell').toBe(0);
    await page.screenshot({ path: `${SCREENS}/ws7-e2e20-08-no-module.png`, fullPage: true });
    const admin = await session(request, NO_COURIERS_ADMIN);
    const create = await api<{ code?: string }>(request, admin, 'POST', '/api/v1/logistics/courier/shipments', {
      sourceType: 'MANUAL',
      service: 'LOCKER',
      parcelSize: 'A',
      weightGrams: 500,
      receiver: { firstName: 'Ewa', lastName: 'Lis', email: 'ewa@example.pl', phone: '600100200' },
      lockerCode: LOCKER,
    });
    expect(create.status, create.text).toBe(402);
    expect(create.body.code).toBe('MODULE_NOT_ENABLED');

    // the owner sees "Kurierzy" in its own menu (a fresh browser context: the admin of the other company is signed in on `page`)
    const ownerContext = await browser.newContext();
    page = await ownerContext.newPage();
    await ssoLogin(page, SALES);
    await gotoSettled(page, '/supplier/couriers');
    await expect(page.getByRole('heading', { name: 'Przesyłki kurierskie' })).toBeVisible(AFTER_RELOAD);
    await expect(page.getByRole('link', { name: 'Kurierzy' }).first()).toBeVisible();
    await expect(page.getByRole('row', { name: new RegExp(escapeRe(poolParcel!.number)) }).first()).toBeVisible();
    await expect(page.getByRole('row', { name: new RegExp(escapeRe(directParcel!.parcel.number)) }).first()).toBeVisible();

    // the parcel of Mega-Trade is invisible to another company: 404 (a missing id answers the same), label denied
    for (const parcel of [poolParcel!, directParcel!.parcel]) {
      const foreign = await api<{ code?: string }>(request, admin, 'GET', `/api/v1/logistics/courier/shipments/${parcel.id}`);
      expect(foreign.status, `foreign parcel ${parcel.number}: ${foreign.text}`).toBe(404);
      const missing = await api<{ code?: string }>(request, admin, 'GET', '/api/v1/logistics/courier/shipments/00000000-0000-0000-0000-00000000e020');
      expect(missing.status).toBe(404);
      expect(foreign.body.code, 'same code as a missing parcel').toBe(missing.body.code);
      const label = await request.get(`${API}/api/v1/logistics/courier/shipments/${parcel.id}/label?format=pdf`, { headers: { Authorization: `Bearer ${admin.token}` } });
      expect([402, 404], `foreign label of ${parcel.number} → ${label.status()}`).toContain(label.status());
      expect((await label.body()).subarray(0, PDF_MAGIC.length).toString('latin1')).not.toBe(PDF_MAGIC);
    }
    expect((await api<unknown[]>(request, admin, 'GET', `/api/v1/logistics/courier/orders/${market!.order.id}`)).body, 'a stranger sees no parcel of the order').toEqual([]);
    const strangerList = await api<Parcel[]>(request, admin, 'GET', '/api/v1/logistics/courier/shipments');
    expect([200, 402]).toContain(strangerList.status);
    if (strangerList.status === 200) expect(strangerList.body.map((p) => p.id)).not.toContain(poolParcel!.id);

    // the buyer: the seller endpoints (detail, label, list, config) are closed to it, the label never leaves the seller
    const buyer = await session(request, BUYER);
    for (const path of [`/shipments/${poolParcel!.id}`, `/shipments/${poolParcel!.id}/label?format=pdf`, '/shipments', '/config']) {
      const r = await request.get(`${API}/api/v1/logistics/courier${path}`, { headers: { Authorization: `Bearer ${buyer.token}` } });
      expect([402, 403, 404], `buyer GET ${path} → ${r.status()}`).toContain(r.status());
      expect((await r.body()).subarray(0, PDF_MAGIC.length).toString('latin1')).not.toBe(PDF_MAGIC);
    }
    // while the buyer's own view of its order works
    expect((await apiOk<OrderParcel[]>(request, buyer, 'GET', `/api/v1/logistics/courier/orders/${market!.order.id}`)).map((p) => p.id)).toEqual([poolParcel!.id]);

    // the seller's own label is the one that downloads
    const own = await request.get(`${API}/api/v1/logistics/courier/shipments/${directParcel!.parcel.id}/label?format=pdf`, { headers: { Authorization: `Bearer ${(await session(request, SALES)).token}` } });
    expect(own.status()).toBe(200);
    expect(own.headers()['content-type']).toContain('application/pdf');
  });

  test('D no 5xx from the gateway, nothing in *.DLT', async ({ request }) => {
    expect(dltGrowth(dltBefore, await dltTotals(request)), 'dlt_messages_total grew (service/topic → records)').toEqual({});
    expect(failures5xx, 'no 5xx from the gateway').toEqual([]);
  });
});
