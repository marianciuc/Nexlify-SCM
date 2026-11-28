import { createHmac } from 'node:crypto';
import { createServer, type IncomingHttpHeaders, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';

import { expect, test, type Page } from '@playwright/test';

import {
  api,
  apiLogin,
  apiOk,
  cancelOrders,
  poll,
  realBackendOnly,
  retryWhileAtUnpaidLimit,
  ssoLogin,
  track5xx,
} from './real-backend-helpers';

/**
 * E2E-03 — import from ERP and outgoing webhooks (vault flow 44, test strategy note 16 §3), against the REAL backend.
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e03-import-webhook.spec.ts
 *
 * 1. Catalog: the seller's COMPANY_ADMIN (Agro-Pol, connection "ERP Comarch Optima") uploads a windows-1250 CSV with
 *    `;` through the import dialog; integration validates the rows, applies the good one through the public inventory
 *    API (`PUT /catalog/offers/by-external/{sku}`) and reports the rest → COMPLETED_WITH_ERRORS; the same file again
 *    returns the existing job. The created offer is archived at the end (no delete API).
 * 2. ERP order: the buyer's connection (Hurtownia Bałtyk, "ERP Symfonia", ORDERS) imports a JSON order flagged for
 *    review → orders creates it as DRAFT/REVIEW → the purchaser submits it in the UI → `OrderStatusChanged` → an
 *    outbound delivery `order.status_changed` for the buyer's webhook subscription. The order is cancelled at the end.
 *    SSRF: a webhook URL on 10.0.0.5 is refused with 422 WEBHOOK_URL_FORBIDDEN.
 * 3. Delivery with HMAC: the local stack has no mock-erp (WireMock exists only on the k3d stand), so the spec runs its
 *    own receiver (node:http on 127.0.0.1, free port) and subscribes it for Hurtownia Bałtyk via the webhooks API
 *    (one reusable subscription per company, its URL re-pointed every run; the secret comes from `secret/rotate`). The
 *    receiver checks the contract of spec 24 §6 / `WebhookSigner`: `X-Nexlify-Signature: t=<unix s>,v1=<hex
 *    HMAC-SHA256(secret, t + "." + body)>` (any v1 may match: both secrets sign for 24 h after a rotation), fresh `t`,
 *    `X-Nexlify-Event-Id` = body `id`, envelope `nexlify.webhook.v1`. integration admits it only when started with
 *    `NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS=127.0.0.1` and `NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP=true` (dev only;
 *    `allowed-hosts` is empty and `allow-http` false by default; `scripts/remote.sh up` and the local E2E runs set both).
 *    The signed delivery is REQUIRED: a refused receiver URL fails the test, unless the stand cannot host the receiver
 *    and the run opts out explicitly with `E2E_WEBHOOK_RECEIVER=off` (then it is recorded as an annotation).
 *
 * Every run uses fresh SKUs / ERP numbers, so the spec can be repeated.
 */
realBackendOnly();

const RUN = Date.now().toString(36).toUpperCase();
const SELLER_ADMIN = 'admin@agropol.pl';
const SELLER_CONNECTION = 'c0000000-0000-0000-0000-000000000201'; // ERP Comarch Optima, CSV_API, OFFERS/RECEIPTS/ORDERS
const BUYER_ADMIN = 'admin@baltyk.pl';
const BUYER_PURCHASER = 'purchaser@baltyk.pl';
const BUYER_CONNECTION = 'c0000000-0000-0000-0000-000000000101'; // ERP Symfonia, JSON_API, ORDERS
const BUYER_WEBHOOK = 'e0000000-0000-0000-0000-000000000101'; // seeded subscription of Hurtownia Bałtyk
const NPK_OFFER = '00000000-0000-0000-0001-000000000001'; // Agro-Pol · Nawóz NPK 15-15-15 25 kg
const PALLET_GTIN = '5901234000048'; // master product "Paleta EUR" (Mega-Trade sells it, Agro-Pol does not)
const SCREENS = '../docs/superpowers/w2-screens';

interface ImportJob {
  id: string;
  status: string;
  created: number;
  updated: number;
  skipped: number;
  errorCount: number;
  issues: { row: number; sku: string; code: string }[];
}
interface SellerOffer {
  id: string;
  sku: string;
  gtin: string;
  status: string;
}
interface WebhookDelivery {
  id: string;
  webhookId: string;
  at: string;
  event: string;
  code: number | null;
  attempt: number;
  status: string;
}
interface Webhook {
  id: string;
  url: string;
  events: string[];
  status: string;
}

/** windows-1250 bytes of a Polish text (the characters this file uses; ASCII passes through). */
function cp1250(text: string): Buffer {
  const map: Record<string, number> = { ą: 0xb9, ć: 0xe6, ę: 0xea, ł: 0xb3, ń: 0xf1, ó: 0xf3, ś: 0x9c, ź: 0x9f, ż: 0xbf, Ł: 0xa3, Ś: 0x8c, Ż: 0xaf };
  return Buffer.from([...text].map((ch) => map[ch] ?? (ch.charCodeAt(0) < 0x80 ? ch.charCodeAt(0) : 0x3f)));
}

const SKU_OK = `E2E03-${RUN}-PAL`;
const CATALOG_CSV = [
  'sku;nazwa;ean;cena_netto;moq;magazyn',
  `${SKU_OK};Paleta EUR używana, klasa A (E2E);${PALLET_GTIN};41,50;10;SZC1`,
  `E2E03-${RUN}-PRICE;Folia ochronna – zła cena;;dwanaście;5;SZC1`,
  `E2E03-${RUN}-GTIN;Taśma z błędnym EAN;5901234000049;12,00;5;SZC1`,
  `E2E03-${RUN}-WH;Karton – zły magazyn;;9,90;5;WAW 1!`,
  '',
].join('\r\n');

/**
 * SSO sign-in like `ssoLogin`, with a longer budget for the code exchange (users → Keycloak, slow on a loaded dev
 * laptop), then let the landing page finish storing the session before the next full reload.
 */
async function login(page: Page, email: string): Promise<void> {
  await ssoLogin(page, email);
  await page.waitForLoadState('networkidle');
}

const createdOrders: string[] = [];
let archiveOfferId: string | null = null;

interface Received {
  headers: IncomingHttpHeaders;
  body: string;
  at: number;
}

/** Local ERP stand-in: records every POST and answers 200. */
async function startReceiver(): Promise<{ server: Server; url: string; received: Received[] }> {
  const received: Received[] = [];
  const server = createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on('data', (c: Buffer) => chunks.push(c));
    req.on('end', () => {
      received.push({ headers: req.headers, body: Buffer.concat(chunks).toString('utf8'), at: Date.now() });
      res.writeHead(200, { 'Content-Type': 'application/json' }).end('{"ok":true}');
    });
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  return { server, url: `http://127.0.0.1:${port}/nexlify/webhooks`, received };
}

/** `t=…,v1=…[,v1=…]` → timestamp + signatures. */
function parseSignature(header: string): { t: number; v1: string[] } {
  const parts = header.split(',').map((p) => p.trim().split('=') as [string, string]);
  return { t: Number(parts.find(([k]) => k === 't')?.[1]), v1: parts.filter(([k]) => k === 'v1').map(([, v]) => v) };
}

test.afterAll(async ({ request }) => {
  await cancelOrders(request, BUYER_PURCHASER, createdOrders);
  if (archiveOfferId) {
    const seller = await apiLogin(request, SELLER_ADMIN);
    await api(request, seller, 'POST', `/api/v1/seller/offers/${archiveOfferId}/archive`);
  }
});

test('E2E-03 / 1: seller imports a windows-1250 catalog CSV — good row applied in inventory, bad rows reported, same file = same job', async ({
  page,
  request,
}) => {
  test.setTimeout(180_000);
  const failures = track5xx(page);
  // One live offer per seller and master product: archive what an aborted earlier run may have left behind.
  const sellerBefore = await apiLogin(request, SELLER_ADMIN);
  const leftovers = await apiOk<{ content: SellerOffer[] }>(request, sellerBefore, 'GET', '/api/v1/seller/offers?size=500');
  for (const o of leftovers.content.filter((x) => x.sku.startsWith('E2E03-') && x.status !== 'ARCHIVED')) {
    await apiOk(request, sellerBefore, 'POST', `/api/v1/seller/offers/${o.id}/archive`);
  }

  await login(page, SELLER_ADMIN);
  await page.goto(`/company/integrations/${SELLER_CONNECTION}`);
  await page.getByRole('button', { name: 'Importuj plik' }).click({ timeout: 45_000 });
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByText('Import pliku')).toBeVisible();
  await dialog.locator('input[type=file]').setInputFiles({ name: `katalog-${RUN}.csv`, mimeType: 'text/csv', buffer: cp1250(CATALOG_CSV) });
  const started = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/v1\/imports$/.test(r.url()));
  await dialog.getByRole('button', { name: 'Importuj', exact: true }).click();
  const startedRes = await started;
  expect(startedRes.status(), await startedRes.text()).toBeLessThan(300);
  const startBody = (await startedRes.json()) as ImportJob;
  // The browser could not decode the file as UTF-8 → it sent base64 + windows-1250 for a server-side decode.
  expect(startedRes.request().postDataJSON()).toMatchObject({ encoding: 'windows-1250', kind: 'OFFERS', connectionId: SELLER_CONNECTION });

  await page.waitForURL(new RegExp(`/company/integrations/imports/${startBody.id}`), { timeout: 20_000 });
  await expect(page.getByText('Zakończono z błędami')).toBeVisible({ timeout: 60_000 });
  await expect(page.getByRole('heading', { name: `Raport importu #${startBody.id}` })).toBeVisible();
  await expect(page.getByText('Błędy (3)')).toBeVisible();
  await page.screenshot({ path: `${SCREENS}/e2e03-01-import-report.png`, fullPage: true });

  const seller = await apiLogin(request, SELLER_ADMIN);
  const job = await apiOk<ImportJob>(request, seller, 'GET', `/api/v1/imports/${startBody.id}`);
  expect(job.status).toBe('COMPLETED_WITH_ERRORS');
  // The good row is applied once. When inventory answers after integration's 10 s domain timeout, the retry with the
  // same Idempotency-Key gets 409 and the row counts as "skipped" although the first call was applied — the offer
  // check below is the authority, the counter is only reported.
  expect(job.created + job.updated + job.skipped).toBe(1);
  if (job.skipped) {
    test.info().annotations.push({ type: 'slow-domain', description: 'valid row counted as skipped (inventory slower than the 10 s domain timeout, idempotent retry → 409)' });
  }
  expect(job.errorCount).toBe(3);
  expect(Object.fromEntries(job.issues.map((i) => [i.sku, i.code]))).toEqual({
    [`E2E03-${RUN}-PRICE`]: 'PRICE_FORMAT',
    [`E2E03-${RUN}-GTIN`]: 'GTIN_INVALID',
    [`E2E03-${RUN}-WH`]: 'WAREHOUSE_CODE',
  });
  test.info().annotations.push({
    type: 'deviation',
    description:
      'Flow 44 names VAT / GEO / DIM row errors; integration validates format rules (price, GTIN check digit, warehouse code) — those are asserted instead.',
  });

  // Applied through the public inventory API: the offer exists for the seller, linked to the master product by GTIN.
  const offers = await apiOk<{ content: SellerOffer[] }>(request, seller, 'GET', '/api/v1/seller/offers?size=500');
  const offer = offers.content.find((o) => o.sku === SKU_OK);
  expect(offer, `offer ${SKU_OK} in GET /seller/offers`).toBeTruthy();
  expect(offer!.gtin).toBe(PALLET_GTIN);
  archiveOfferId = offer!.id;

  // Same file again (new Idempotency-Key) → integration returns the existing job (contentHash), nothing is re-applied.
  const again = await api<ImportJob>(request, seller, 'POST', '/api/v1/imports', {
    connectionId: SELLER_CONNECTION,
    kind: 'OFFERS',
    fileName: `katalog-${RUN}-ponownie.csv`,
    sizeBytes: CATALOG_CSV.length,
    idempotencyKey: `e2e03-${RUN}-again`,
    dryRun: false,
    contentBase64: cp1250(CATALOG_CSV).toString('base64'),
    encoding: 'windows-1250',
  });
  expect(again.status).toBe(200);
  expect(again.body.id).toBe(startBody.id);

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});

test('E2E-03 / 2: ERP order import → DRAFT for review → buyer submits → order.status_changed delivery; SSRF guard', async ({
  page,
  request,
}) => {
  test.setTimeout(360_000);
  const failures = track5xx(page);
  const admin = await apiLogin(request, BUYER_ADMIN);

  // SSRF (spec 24 §6): a private address is refused on save.
  const ssrf = await api<{ code: string }>(request, admin, 'POST', '/api/v1/webhooks', { url: 'https://10.0.0.5/hooks/nexlify', events: ['order.status_changed'] });
  expect(ssrf.status).toBe(422);
  expect(ssrf.body.code).toBe('WEBHOOK_URL_FORBIDDEN');

  // The buyer's seeded subscription to order.status_changed; saving it again re-activates it after earlier failures.
  const hooks = await apiOk<Webhook[]>(request, admin, 'GET', '/api/v1/webhooks');
  const hook = hooks.find((w) => w.id === BUYER_WEBHOOK);
  expect(hook, 'seeded webhook of Hurtownia Bałtyk').toBeTruthy();
  const saved = await apiOk<Webhook>(request, admin, 'PUT', `/api/v1/webhooks/${BUYER_WEBHOOK}`, { id: BUYER_WEBHOOK, url: hook!.url, events: hook!.events });
  expect(saved.status).not.toBe('DISABLED'); // ACTIVE, or RETRYING after failed deliveries of an earlier run
  expect(saved.events).toContain('order.status_changed');
  const since = Date.now() - 5_000;

  // Our receiver as a second subscription of the buyer (reused across runs: there is no DELETE /webhooks/{id}).
  const receiver = await startReceiver();
  let receiverHook: Webhook | null = null;
  let secret: string | null = null;
  const previous = hooks.find((w) => w.url.startsWith('http://127.0.0.1:'));
  const savedReceiver = previous
    ? await api<Webhook & { code?: string }>(request, admin, 'PUT', `/api/v1/webhooks/${previous.id}`, { id: previous.id, url: receiver.url, events: ['order.status_changed'] })
    : await api<Webhook & { code?: string }>(request, admin, 'POST', '/api/v1/webhooks', { url: receiver.url, events: ['order.status_changed'] });
  if (savedReceiver.status < 300) {
    receiverHook = savedReceiver.body;
    secret = (await apiOk<{ secret: string }>(request, admin, 'POST', `/api/v1/webhooks/${receiverHook.id}/secret/rotate`)).secret;
    expect(secret, 'rotated secret is returned once in clear text').toBeTruthy();
  } else {
    expect(savedReceiver.status, savedReceiver.text).toBe(422);
    expect(savedReceiver.body.code).toBe('WEBHOOK_URL_FORBIDDEN');
    receiver.server.close();
    expect(
      process.env.E2E_WEBHOOK_RECEIVER,
      'integration refused the local receiver (WEBHOOK_URL_FORBIDDEN): start it with NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS=127.0.0.1 ' +
        'NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP=true, or opt out with E2E_WEBHOOK_RECEIVER=off'
    ).toBe('off');
    test.info().annotations.push({
      type: 'not covered',
      description:
        'HMAC delivery to a local receiver: integration refuses http://127.0.0.1 (WEBHOOK_URL_FORBIDDEN) — start it with ' +
        'NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS=127.0.0.1 NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP=true (dev only) or run on the k3d stand with mock-erp',
    });
  }

  // ERP order (JSON rows, Polish column aliases of orders' import): one line of Agro-Pol's NPK, flagged for review.
  const erpNumber = `ZK/E2E03/${RUN}`;
  const content = JSON.stringify([{ nr: erpNumber, oferta: NPK_OFFER, ilosc: '10', cena_netto: '1,00', do_weryfikacji: 'true' }]);
  const started = await apiOk<ImportJob>(request, admin, 'POST', '/api/v1/imports', {
    connectionId: BUYER_CONNECTION,
    kind: 'ORDERS',
    fileName: `zamowienie-${RUN}.json`,
    sizeBytes: content.length,
    rows: 1,
    idempotencyKey: `e2e03-${RUN}-order`,
    dryRun: false,
    content,
  });
  const job = await poll(
    async () => {
      const j = await apiOk<ImportJob>(request, admin, 'GET', `/api/v1/imports/${started.id}`);
      return /COMPLETED|FAILED|REJECTED/.test(j.status) ? j : null;
    },
    'order import job finished'
  );
  expect(job.issues, JSON.stringify(job.issues)).toEqual([]);
  expect(job.status).toBe('COMPLETED');
  // Same as the catalog row: a slow orders answer + idempotent retry reports the applied row as "skipped".
  expect(job.created + job.skipped).toBe(1);
  if (job.skipped) {
    test.info().annotations.push({ type: 'slow-domain', description: 'order row counted as skipped (orders slower than the 10 s domain timeout, idempotent retry)' });
  }

  const buyer = await apiLogin(request, BUYER_PURCHASER);
  type Order = { id: string; number: string; status: string; placedBy: string; importFlags?: string[] };
  const order = await poll(
    async () => {
      const orders = await apiOk<Order[] | { content: Order[] }>(request, buyer, 'GET', '/api/v1/orders?role=buyer');
      return (Array.isArray(orders) ? orders : orders.content).find((o) => o.placedBy.includes(erpNumber)) ?? null;
    },
    `order placed by "Import ERP ${erpNumber}"`,
    30_000
  );
  createdOrders.push(order!.id);
  expect(order!.status).toBe('DRAFT');
  // The ERP price (1,00) is only compared with the server price: both flags send it to review.
  expect(order!.importFlags).toEqual(expect.arrayContaining(['REVIEW', 'PRICE_MISMATCH']));

  // The purchaser reviews and submits the imported draft in the UI.
  await login(page, BUYER_PURCHASER);
  await page.goto(`/buyer/orders/${order!.id}`);
  await expect(page.getByText('Import z ERP czeka na Twoją weryfikację')).toBeVisible({ timeout: 45_000 });
  await page.screenshot({ path: `${SCREENS}/e2e03-02-erp-draft-review.png`, fullPage: true });
  // The buyer is shared with the parallel checkout specs: a submit at its unpaid-orders limit (R4) is repeated.
  const submit = await retryWhileAtUnpaidLimit('submit of the imported draft', async () => {
    const submitted = page.waitForResponse((r) => r.request().method() === 'POST' && r.url().endsWith(`/orders/${order!.id}/submit`));
    await page.getByRole('button', { name: 'Złóż zamówienie' }).click();
    const res = await submitted;
    return { status: res.status(), body: await res.text() };
  });
  expect(submit.status, submit.body).toBeLessThan(300);
  await expect(page.getByText('Import z ERP czeka na Twoją weryfikację')).toBeHidden({ timeout: 20_000 });

  // OrderStatusChanged (order-events) → integration → outbound delivery for the buyer's subscription.
  const delivery = await poll(
    async () => {
      const list = await apiOk<WebhookDelivery[]>(request, admin, 'GET', `/api/v1/webhooks/deliveries?webhookId=${BUYER_WEBHOOK}`);
      return list.find((d) => d.event === 'order.status_changed' && Date.parse(d.at) >= since && d.attempt >= 1) ?? null;
    },
    'order.status_changed delivery attempted',
    90_000
  );
  expect(['DELIVERED', 'RETRYING', 'DEAD']).toContain(delivery.status);
  test.info().annotations.push({
    type: 'note',
    description: `seeded ERP subscription (${hook!.url}, not resolvable locally): delivery recorded and attempted — status ${delivery.status}, attempt ${delivery.attempt}`,
  });

  if (receiverHook && secret) {
    // The same OrderStatusChanged reaches our receiver: signed per spec 24 §6, recorded as DELIVERED with 200.
    const hit = await poll(
      async () =>
        receiver.received.find((r) => {
          if (r.headers['x-nexlify-event-type'] !== 'order.status_changed') return false;
          const data = (JSON.parse(r.body) as { data?: { orderId?: string; orderNumber?: string } }).data ?? {};
          return data.orderId === order!.id || data.orderNumber === order!.number;
        }) ?? null,
      `receiver got order.status_changed of ${order!.number}`,
      90_000
    );
    receiver.server.close();
    const header = String(hit.headers['x-nexlify-signature'] ?? '');
    const { t, v1 } = parseSignature(header);
    expect(Math.abs(Date.now() / 1000 - t), `signature timestamp fresh (${header})`).toBeLessThan(300);
    const expected = createHmac('sha256', secret).update(`${t}.${hit.body}`, 'utf8').digest('hex');
    expect(v1, 'one v1 = HMAC-SHA256(secret, t + "." + raw body)').toContain(expected);
    const tampered = createHmac('sha256', secret).update(`${t}.${hit.body} `, 'utf8').digest('hex');
    expect(v1).not.toContain(tampered);
    const envelope = JSON.parse(hit.body) as { schema: string; id: string; type: string; occurredAt: string };
    expect(envelope.schema).toBe('nexlify.webhook.v1');
    expect(envelope.type).toBe('order.status_changed');
    expect(hit.headers['x-nexlify-event-id']).toBe(envelope.id);
    expect(hit.headers['x-nexlify-delivery-id']).toBeTruthy();
    expect(String(hit.headers['content-type'])).toContain('application/json');
    const recorded = await poll(
      async () => {
        const list = await apiOk<WebhookDelivery[]>(request, admin, 'GET', `/api/v1/webhooks/deliveries?webhookId=${receiverHook!.id}`);
        return list.find((d) => d.id === hit.headers['x-nexlify-delivery-id'] && d.status === 'DELIVERED') ?? null;
      },
      'receiver delivery recorded as DELIVERED',
      30_000
    );
    expect(recorded.code).toBe(200);
    // Evidence in the run log (the line reporter prints stdout): what exactly was verified.
    console.log(
      `E2E-03 HMAC verified: ${String(hit.headers['x-nexlify-event-type'])} of ${order!.number} → ${receiver.url}, ` +
        `t=${t}, v1 matches HMAC-SHA256(secret, t + "." + body) (${v1.length} signature(s)), delivery ${recorded.id} DELIVERED ${recorded.code}`
    );
  }
  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
