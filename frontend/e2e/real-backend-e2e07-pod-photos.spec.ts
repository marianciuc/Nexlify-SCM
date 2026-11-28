import { deflateSync } from 'node:zlib';

import { expect, test, type APIRequestContext } from '@playwright/test';

import {
  AFTER_RELOAD,
  API,
  api,
  apiOk,
  cancelOrders,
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
 * E2E-07 "Proof of Delivery photos" (flow 40 §5 checkpoint 7, flow 42 evidence, vault 10 §5/§8) against the REAL
 * backend, on a trip created by the test itself (never the seeded TR-0427):
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e07-pod-photos.spec.ts
 *
 *   1. buyer quote + checkout through the API (one Agro-Pol order to Katowice), both invoices paid by bank transfer;
 *   2. the seller picks, packs and releases → planning run of the pool day → approved → driver assigned;
 *   3. the driver starts, picks up and at the delivery stop uploads PoD photos (multipart `file`):
 *      a non-image (PDF bytes declared as image/jpeg) → 422 `POD_PHOTO_TYPE_NOT_ALLOWED` (magic bytes, not the
 *      header), a photo over 2 MB → 413 `POD_PHOTO_TOO_LARGE`, a PNG and a JPEG → 201; then `DELIVERED`;
 *   4. the buyer and the seller of the order list the photos and download the same bytes (content type + length +
 *      SHA-256), the carrier's planner too; a foreign company (Mega-Trade) gets 403 `POD_ACCESS_DENIED`;
 *   5. the PoD summary of the trip counts the stored photos, and the buyer's order (tab "Dostawa") shows the thumbnails.
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';
const SELLER_WAREHOUSE = 'warehouse@agropol.pl';
const SELLER = 'sales@agropol.pl';
const FOREIGN = 'sales@megatrade.pl';
const OFFER = '30000000-0000-0000-0000-000000000007'; // Rękawice nitrylowe M, 100 szt. (Agro-Pol, MOQ 10)
const LOCATION = '20000000-0000-0000-0000-000000001008'; // Oddział Katowice
const SEEDED_TRIP = 'TR-0427';

interface Invoice { id: string; number: string; kind: string; gross: string; paid: string; status: string }
interface Order { id: string; number: string; status: string; invoices: Invoice[] }
interface StopShipment { orderNumber: string; shipmentNumber: string }
interface PlanTrip { id: string; vehicleType: string; plate: string; stops: { kind: string; shipments?: StopShipment[] }[] }
interface PlanningRun { id: string; date: string; status: string; trips?: PlanTrip[]; error?: string }
interface DriverStop {
  id: string;
  type: string;
  status: string;
  shipments?: StopShipment[];
  units?: { sscc: string; scanned: boolean }[];
  pod?: { signerName: string; photos: number } | null;
}
interface DriverTrip { id: string; number: string; status: string; stops: DriverStop[] }
interface PodPhoto { id: string; stopId: string; seq: number; contentType: string; size: number; sha256: string; url: string }
interface StopPhotos { stopId: string; tripNumber: string; shipmentNumbers: string[]; signerName: string | null; photos: PodPhoto[] }

// ---------------------------------------------------------------------------------------------------- test images

const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});
function crc32(buf: Buffer): number {
  let c = 0xffffffff;
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff]! ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}
function chunk(type: string, data: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length);
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(body));
  return Buffer.concat([len, body, crc]);
}
/** A valid 16×16 RGB PNG with a run-specific colour (so the SHA-256 differs per run). */
function png(seed: number): Buffer {
  const w = 16;
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0);
  ihdr.writeUInt32BE(w, 4);
  ihdr[8] = 8;
  ihdr[9] = 2;
  const rows = Buffer.alloc((w * 3 + 1) * w);
  for (let y = 0; y < w; y++) {
    for (let x = 0; x < w; x++) {
      const o = y * (w * 3 + 1) + 1 + x * 3;
      rows[o] = (seed + x * 16) & 0xff;
      rows[o + 1] = (seed >> 8) & 0xff;
      rows[o + 2] = (y * 16) & 0xff;
    }
  }
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(rows)), chunk('IEND', Buffer.alloc(0))]);
}
/** A real 24×24 baseline JPEG; a COM segment with the seed right after SOI makes the bytes run-specific. */
const JPEG_24 = Buffer.from(
  '/9j/4AAQSkZJRgABAQAASABIAAD/4QBMRXhpZgAATU0AKgAAAAgAAYdpAAQAAAABAAAAGgAAAAAAA6ABAAMAAAABAAEAAKACAAQAAAABAAAAGKADAAQAAAABAAAAGAAAAAD/wAARCAAYABgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9sAQwAEBAQEBAQGBAQGCQYGBgkMCQkJCQwPDAwMDAwPEg8PDw8PDxISEhISEhISFRUVFRUVGRkZGRkcHBwcHBwcHBwc/9sAQwEEBQUHBwcMBwcMHRQQFB0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0dHR0d/90ABAAC/9oADAMBAAIRAxEAPwBf2fDLH46uUiSNJF06Qbkw2cSR+5H419rRS3BB82MljwT0r4Y/Z4vxYeN7q6aGW52WDL5cK73+aaFc7fQZyT2GTX6CP++jwWUZwcHt+tepmf8AG+SOLBx/dfMw3W5Z0MZVUVskFSTj2IYY/WrPNXGYJbc4QEnk8Z5+tUvMj/vD868WUY33/F/5nem/6sf/0PtqOCzhbfDFFGx4yqqp/MVNuX1H51TorEo1CYvKBaQMRnC5GB+FQbk9RVKirYH/2Q==',
  'base64'
);
function jpeg(seed: number): Buffer {
  const text = Buffer.from(`E2E-07 ${seed}`, 'ascii');
  const com = Buffer.alloc(4);
  com.writeUInt16BE(0xfffe, 0);
  com.writeUInt16BE(text.length + 2, 2);
  return Buffer.concat([JPEG_24.subarray(0, 2), com, text, JPEG_24.subarray(2)]);
}
/** JPEG signature followed by filler: big enough for the 2 MB limit (rejected before anything decodes it). */
function oversizedJpeg(size: number): Buffer {
  const head = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01]);
  return Buffer.concat([head, Buffer.alloc(size - head.length, 0x20)]);
}
async function sha256(buf: Buffer): Promise<string> {
  const { createHash } = await import('node:crypto');
  return createHash('sha256').update(buf).digest('hex');
}

// ---------------------------------------------------------------------------------------------------- helpers

async function order(request: APIRequestContext, id: string): Promise<Order> {
  return apiOk<Order>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/orders/${id}`);
}

async function planAndApprove(request: APIRequestContext, date: string, shipmentNumber: string): Promise<PlanningRun> {
  const open = ['QUEUED', 'MATRIX', 'SOLVING', 'PROPOSED'];
  const contains = (r: PlanningRun) => (r.trips ?? []).some((t) => t.stops.some((st) => st.shipments?.some((sh) => sh.shipmentNumber === shipmentNumber)));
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
      await apiOk(request, await apiLogin(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/approve`);
      return run;
    }
    if (run.status === 'PROPOSED') {
      await apiOk(request, await apiLogin(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/reject`, { reason: 'OTHER', comment: 'E2E-07: run without the shipment of this test' });
    }
  }
  throw new Error(`no planning run of ${date} with ${shipmentNumber}`);
}

async function driverEvent(request: APIRequestContext, tripNumber: string, type: string, payload: Record<string, unknown>): Promise<DriverTrip> {
  const driver = await apiLogin(request, 'driver@nexlify.pl');
  const r = await apiOk<{ trip: DriverTrip }>(request, driver, 'POST', `/api/v1/logistics/driver/trips/${encodeURIComponent(tripNumber)}/events`, {
    id: `e2e07-${type}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    tripId: tripNumber,
    payload,
  });
  return r.trip;
}

/** Multipart upload as the driver; returns status + parsed body. */
async function upload(request: APIRequestContext, stopId: string, name: string, mimeType: string, buffer: Buffer) {
  const driver = await apiLogin(request, 'driver@nexlify.pl');
  const res = await request.post(`${API}/api/v1/logistics/driver/stops/${stopId}/pod/photos`, {
    headers: { Authorization: `Bearer ${driver.token}` },
    multipart: { file: { name, mimeType, buffer } },
    timeout: 60_000,
  });
  const text = await res.text();
  let body: unknown = text;
  try {
    body = JSON.parse(text);
  } catch {
    // not JSON
  }
  return { status: res.status(), body, text };
}

async function download(request: APIRequestContext, who: ApiSession, url: string) {
  const res = await request.get(`${API}${url}`, { headers: { Authorization: `Bearer ${who.token}`, Accept: 'image/*' } });
  return { status: res.status(), type: res.headers()['content-type'] ?? '', body: await res.body() };
}

const created: string[] = [];
let openTrip: string | null = null;

test.afterAll(async ({ request }) => {
  test.setTimeout(180_000);
  if (openTrip) {
    // Close the rest of our own trip so it does not hold the vehicle and the driver (failure path only).
    const trip = openTrip;
    await (async () => {
      let view = await driverEvent(request, trip, 'TRIP_STARTED', {});
      for (const stop of view.stops.filter((st) => st.status !== 'done' && st.status !== 'failed')) {
        if (stop.type === 'pickup') {
          await driverEvent(request, trip, 'PICKUP_PARTIAL', { stopId: stop.id, reason: 'NOT_READY', comment: 'E2E-07 cleanup' });
          view = await driverEvent(request, trip, 'PICKUP_FINISHED', { stopId: stop.id });
        } else {
          view = await driverEvent(request, trip, 'DELIVERY_FAILED', { stopId: stop.id, reason: 'OTHER', comment: 'E2E-07 cleanup' });
        }
      }
      await driverEvent(request, trip, 'TRIP_FINISHED', {});
    })().catch((e: unknown) => console.warn(`cleanup ${trip}: ${String(e)}`));
  }
  await cancelOrders(request, BUYER, created);
});

test('E2E-07: driver uploads PoD photos on a fresh trip, buyer and seller download them, others get 403', async ({ page, request }) => {
  test.setTimeout(900_000);
  const failures = track5xx(page);
  const seed = Date.now() % 0xffffff;

  // --- 1. Order through the API, paid by bank transfer ------------------------------------------------------------
  // Sourcing precondition: every run consumes 10 gloves from WAW1 (the warehouse nearest to Katowice); below the order
  // quantity the Allocator would source SZC1, whose route to Katowice no solo day can serve (shared with E2E-01).
  const received = await ensureStock(request, SELLER_WAREHOUSE, { productName: 'Rękawice nitrylowe M, 100 szt.', warehouseCode: 'WAW1', minAvailable: 50, unitPrice: '15.20', spec: 'E2E-07' });
  if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} gloves into WAW1 (precondition)` });
  const buyer = await apiLogin(request, BUYER);
  const lines = [{ offerId: OFFER, quantity: 10 }];
  const quote = await apiOk<{ quotes: { quoteId: string; sellerId: string; defaultWindowId: string }[] }>(request, buyer, 'POST', '/api/v1/checkout/quote', { lines, locationId: LOCATION });
  expect(quote.quotes, 'one seller quote').toHaveLength(1);
  const q = quote.quotes[0]!;
  // The buyer is shared with the parallel checkout specs: a checkout at its unpaid-orders limit (R4) is repeated.
  const placedRes = await retryWhileAtUnpaidLimit('checkout of E2E-07', async () => {
    const r = await api(request, buyer, 'POST', '/api/v1/checkout', {
      locationId: LOCATION,
      lines,
      windows: { [q.sellerId]: q.defaultWindowId },
      quoteIds: [q.quoteId],
      acceptChangedQuote: true,
    });
    return { status: r.status, body: r.text };
  });
  expect(placedRes.status, placedRes.body).toBeLessThan(300);
  const placed = JSON.parse(placedRes.body) as { orders: { id: string; number: string }[] };
  expect(placed.orders).toHaveLength(1);
  const placedOrder = placed.orders[0]!;
  created.push(placedOrder.id);
  const invoiced = await poll(async () => {
    const o = await order(request, placedOrder.id);
    return o.status === 'AWAITING_PAYMENT' && o.invoices.length >= 2 ? o : null;
  }, `${placedOrder.number} reserved and invoiced`, 120_000);
  const bookedAt = new Date().toISOString().slice(0, 10);
  for (const inv of invoiced.invoices) {
    const rest = Math.round(Number(inv.gross) * 100) - Math.round(Number(inv.paid) * 100);
    if (rest <= 0) continue;
    const booker = await apiLogin(request, inv.kind === 'GOODS' ? 'finance@agropol.pl' : 'finance@nexlify.pl');
    await apiOk(request, booker, 'POST', `/api/v1/billing/invoices/${encodeURIComponent(inv.id)}/payments`, {
      invoiceId: inv.id,
      amount: (rest / 100).toFixed(2),
      bookedAt,
      reference: `E2E-07 ${inv.number}`,
    });
  }
  await poll(async () => (await order(request, placedOrder.id)).status === 'IN_PROCESSING', `${placedOrder.number} IN_PROCESSING`, 120_000);

  // --- 2. Pick, pack, release → planning run → approve → assign ----------------------------------------------------
  const wh = await apiLogin(request, SELLER_WAREHOUSE);
  const fo = await poll(async () => {
    const list = await api<{ id: string; orderNumber: string; lines: { id: string; quantity: number }[] }[]>(request, wh, 'GET', '/api/v1/fulfillment/orders');
    return list.status === 200 ? list.body.find((f) => f.orderNumber === placedOrder.number) ?? null : null;
  }, `fulfilment order ${placedOrder.number}`, 90_000);
  for (const line of fo.lines) {
    await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placedOrder.id}/picks`, { orderId: placedOrder.id, lineId: line.id, quantity: line.quantity });
  }
  await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placedOrder.id}/handling-units`);
  await apiOk(request, wh, 'POST', `/api/v1/fulfillment/orders/${placedOrder.id}/ready`);
  const shipment = await poll(async () => {
    const r = await api<{ shipmentNumber: string; status: string; poolDate: string }[]>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/logistics/shipments?orderId=${placedOrder.id}`);
    return r.status === 200 && r.body.length === 1 && r.body[0]!.status === 'READY_FOR_PLANNING' ? r.body[0]! : null;
  }, `${placedOrder.number}: shipment READY_FOR_PLANNING`, 90_000);

  // Trips that exist before planning (incl. the parked TR-0427 of a long-lived stand): the trip of this test must be
  // new. Trip numbers are a sequence, so on a fresh stand without the parked trip a new trip may itself be TR-0427 —
  // the guard compares with the trips that existed, not with the number.
  const tripsBefore = new Set((await apiOk<{ id: string }[]>(request, await apiLogin(request, 'planner@nexlify.pl'), 'GET', '/api/v1/logistics/trips')).map((t) => t.id));
  const run = await planAndApprove(request, shipment.poolDate, shipment.shipmentNumber);
  const planned = (run.trips ?? []).find((t) => t.stops.some((st) => st.shipments?.some((sh) => sh.shipmentNumber === shipment.shipmentNumber)))!;
  expect(tripsBefore.has(planned.id), `trip ${planned.id} created by this run, not an existing one (e.g. the parked ${SEEDED_TRIP})`).toBe(false);
  const planner = await apiLogin(request, 'planner@nexlify.pl');
  await apiOk(request, planner, 'POST', `/api/v1/logistics/trips/${encodeURIComponent(planned.id)}/assignment`, { runId: run.id, driver: 'drv-mazur', plate: planned.plate });
  test.info().annotations.push({ type: 'trip', description: `run ${run.id} (${shipment.poolDate}) → ${planned.id} ${planned.vehicleType} ${planned.plate}, shipment ${shipment.shipmentNumber}` });

  // --- 3. Driver: start, pick up, PoD photos at the delivery stop --------------------------------------------------
  let trip = await driverEvent(request, planned.id, 'TRIP_STARTED', {});
  openTrip = planned.id;
  const isOurs = (st: DriverStop) => st.shipments?.some((sh) => sh.shipmentNumber === shipment.shipmentNumber) ?? false;
  for (const stop of trip.stops.filter((st) => st.type === 'pickup' && isOurs(st))) {
    await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: stop.id });
    for (const unit of stop.units ?? []) await driverEvent(request, planned.id, 'HU_SCANNED', { stopId: stop.id, sscc: unit.sscc });
    if (planned.vehicleType !== 'VAN') await driverEvent(request, planned.id, 'SEAL_RECORDED', { stopId: stop.id, number: `E2E07-${seed}`, photos: 1 });
    trip = await driverEvent(request, planned.id, 'PICKUP_FINISHED', { stopId: stop.id });
  }
  const delivery = trip.stops.find((st) => st.type === 'delivery' && isOurs(st))!;
  expect(delivery, 'our delivery stop').toBeTruthy();
  await driverEvent(request, planned.id, 'STOP_ARRIVED', { stopId: delivery.id });

  const notImage = await upload(request, delivery.id, 'fake.jpg', 'image/jpeg', Buffer.from(`%PDF-1.7\n${seed}\n%%EOF`));
  expect(notImage.status, `non-image: ${notImage.text}`).toBe(422);
  expect((notImage.body as { code: string }).code).toBe('POD_PHOTO_TYPE_NOT_ALLOWED');
  const tooLarge = await upload(request, delivery.id, 'big.jpg', 'image/jpeg', oversizedJpeg(2 * 1024 * 1024 + 1));
  expect(tooLarge.status, `oversized: ${tooLarge.text.slice(0, 200)}`).toBe(413);
  expect((tooLarge.body as { code: string }).code).toBe('POD_PHOTO_TOO_LARGE');

  const images = [
    { name: `pod-${seed}.png`, mimeType: 'image/png', buffer: png(seed) },
    { name: `pod-${seed}.jpg`, mimeType: 'image/jpeg', buffer: jpeg(seed) },
  ];
  const stored: PodPhoto[] = [];
  for (const img of images) {
    const r = await upload(request, delivery.id, img.name, img.mimeType, img.buffer);
    expect(r.status, `upload ${img.name}: ${r.text}`).toBe(201);
    const [photo] = r.body as PodPhoto[];
    expect(photo!.contentType).toBe(img.mimeType);
    expect(photo!.size).toBe(img.buffer.length);
    expect(photo!.sha256).toBe(await sha256(img.buffer));
    stored.push(photo!);
  }
  trip = await driverEvent(request, planned.id, 'DELIVERED', { stopId: delivery.id, signerName: 'Joanna Wiśniewska (E2E-07)', photos: images.length });
  expect(trip.stops.find((st) => st.id === delivery.id)?.pod?.photos, 'driver view PoD photo count').toBe(images.length);

  // --- 4. Order parties + carrier download the same bytes; a foreign company gets 403 ------------------------------
  for (const email of [BUYER, SELLER]) {
    const who = await apiLogin(request, email);
    const list = await apiOk<StopPhotos[]>(request, who, 'GET', `/api/v1/logistics/orders/${placedOrder.id}/pod/photos`);
    const ours = list.find((s) => s.stopId === delivery.id);
    expect(ours, `${email}: our delivery stop listed`).toBeTruthy();
    expect(ours!.tripNumber).toBe(planned.id);
    expect(ours!.signerName).toBe('Joanna Wiśniewska (E2E-07)');
    expect(ours!.photos.map((p) => p.id).sort()).toEqual(stored.map((p) => p.id).sort());
    for (const [i, p] of stored.entries()) {
      const file = await download(request, who, p.url);
      expect(file.status, `${email} downloads ${p.id}`).toBe(200);
      expect(file.type).toContain(images[i]!.mimeType);
      expect(file.body.length).toBe(images[i]!.buffer.length);
      expect(await sha256(file.body)).toBe(p.sha256);
    }
  }
  const carrier = await download(request, planner, stored[0]!.url);
  expect(carrier.status, 'carrier (planner) downloads').toBe(200);
  const foreign = await apiLogin(request, FOREIGN);
  const denied = await download(request, foreign, stored[0]!.url);
  expect(denied.status, 'foreign company download').toBe(403);
  expect(JSON.parse(denied.body.toString()).code).toBe('POD_ACCESS_DENIED');
  const deniedList = await api<{ code: string }>(request, foreign, 'GET', `/api/v1/logistics/stops/${delivery.id}/pod/photos`);
  expect(deniedList.status).toBe(403);
  expect(deniedList.body.code).toBe('POD_ACCESS_DENIED');
  const deniedOrder = await api<{ code: string }>(request, foreign, 'GET', `/api/v1/logistics/orders/${placedOrder.id}/pod/photos`);
  expect(deniedOrder.status).toBe(403);

  // --- 5. Trip PoD summary + buyer UI (SCR-108 "Dostawa" thumbnails) ---------------------------------------------------------
  const tripView = await apiOk<{ stops: { kind: string; shipments?: StopShipment[]; pod?: { photos: number } }[] }>(request, planner, 'GET', `/api/v1/logistics/trips/${encodeURIComponent(planned.id)}`);
  const podStop = tripView.stops.find((st) => st.kind === 'DELIVERY' && st.shipments?.some((sh) => sh.shipmentNumber === shipment.shipmentNumber));
  expect(podStop?.pod?.photos, 'trip PoD summary counts the stored photos').toBe(images.length);

  if (trip.stops.every((st) => st.status === 'done' || st.status === 'failed')) {
    await driverEvent(request, planned.id, 'TRIP_FINISHED', {});
    openTrip = null;
  } else {
    openTrip = null; // shared with shipments of other orders of the pool day: left IN_PROGRESS for their stops
    test.info().annotations.push({ type: 'shared trip', description: `${planned.id} carries other shipments; left IN_PROGRESS after our stops` });
  }

  await poll(async () => (await order(request, placedOrder.id)).status === 'DELIVERED', `${placedOrder.number} DELIVERED`, 90_000);
  await ssoLogin(page, BUYER);
  await page.goto(`/buyer/orders/${placedOrder.id}`);
  await page.getByRole('tab', { name: 'Dostawa' }).click(AFTER_RELOAD);
  const thumbs = page.getByTestId('pod-photo-gallery').locator('img[data-pod-photo-id]');
  await expect(thumbs).toHaveCount(images.length, AFTER_RELOAD);
  for (const p of stored) {
    const img = page.locator(`img[data-pod-photo-id="${p.id}"]`);
    await expect(img).toBeVisible();
    await expect.poll(() => img.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0), { message: `photo ${p.id} decoded` }).toBe(true);
  }
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e07-pod-photos.png', fullPage: true });

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
