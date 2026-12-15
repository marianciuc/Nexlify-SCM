import { execFileSync } from 'node:child_process';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

/**
 * Shared helpers of the opt-in specs against the REAL backend (`E2E_REAL_BACKEND=1`, dev stack from
 * `backend/scripts/dev-up.sh`, Vite with `VITE_FIXTURES=false VITE_API_URL=http://localhost:8090` on :3000).
 *
 * - UI sign-in goes through Keycloak SSO (realm `nexlify`), like `real-backend-golden-path.spec.ts`.
 * - API steps of other roles use the password login of profile `local` (`POST /api/v1/auth/login`, ADR-005 / ADR-022:
 *   enabled only in profiles `local` and `test`) and call the gateway with the opaque access token.
 */
export const BASE = process.env.E2E_BASE_URL ?? 'http://localhost:3000';
export const API = process.env.E2E_API_URL ?? 'http://localhost:8090';
export const PASSWORD = process.env.E2E_PASSWORD ?? 'Demo1234!';
/** A full reload first restores the session (POST /auth/refresh) before any data query. */
export const AFTER_RELOAD = { timeout: 20_000 };

export function realBackendOnly(): void {
  test.skip(process.env.E2E_REAL_BACKEND !== '1', 'set E2E_REAL_BACKEND=1 (needs dev-up.sh + vite with VITE_FIXTURES=false)');
  test.use({ baseURL: BASE, locale: 'pl-PL' });
  test.describe.configure({ mode: 'serial' });
}

const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';

/** SQL in the database of one service (`nexlify_<service>`, ADR-051), for state no API exposes. Returns psql's bare output. */
export function serviceSql(service: string, sql: string): string {
  return execFileSync(
    'docker',
    ['exec', POSTGRES_CONTAINER, 'psql', '-U', 'postgres', '-d', `nexlify_${service}`, '-v', 'ON_ERROR_STOP=1', '-tAc', sql],
    { encoding: 'utf8' }
  ).trim();
}

const pendingRefresh = new WeakMap<Page, Set<unknown>>();

/** Counts the page's in-flight `POST /api/v1/auth/refresh` calls (see `gotoSettled`). Idempotent per page. */
function watchRefresh(page: Page): void {
  if (pendingRefresh.has(page)) return;
  const pending = new Set<unknown>();
  pendingRefresh.set(page, pending);
  const isRefresh = (url: string, method: string) => method === 'POST' && url.includes('/api/v1/auth/refresh');
  page.on('request', (r) => isRefresh(r.url(), r.method()) && pending.add(r));
  page.on('requestfinished', (r) => pending.delete(r));
  page.on('requestfailed', (r) => pending.delete(r));
}

/**
 * Full-page navigation that does not race the app's scheduled token refresh. Refresh tokens rotate server-side
 * (GETDEL), so a reload that aborts a refresh in flight loses the rotated token: the new page gets 401 on its
 * restore, falls back to a fresh Keycloak sign-in and lands on the default workspace, not on `url`.
 * Waits (condition, not a sleep) until no refresh is in flight, then navigates and asserts the URL survived.
 */
export async function gotoSettled(page: Page, url: string): Promise<void> {
  watchRefresh(page);
  const pending = pendingRefresh.get(page)!;
  await expect.poll(() => pending.size, { message: 'in-flight token refresh', timeout: 30_000, intervals: [50, 100, 250] }).toBe(0);
  await page.goto(url);
  await expect(page, 'deep link survived the session restore').toHaveURL(new RegExp(`${url.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&')}$`), { timeout: 30_000 });
}

/**
 * SSO sign-in that tolerates a loaded dev machine: the login screen gives Keycloak 4 s for its discovery document
 * (else "Spróbuj ponownie"), and the code exchange on /auth/callback (users → Keycloak → Redis) can take > 30 s.
 * Waits for the URL to commit instead of the `load` event of the landing page.
 */
export async function ssoLogin(page: Page, email: string, password: string = PASSWORD): Promise<void> {
  watchRefresh(page);
  await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
  await page.goto('/auth/login');
  const retry = page.getByRole('button', { name: 'Spróbuj ponownie' });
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
  await page.fill('#password', password);
  await Promise.all([page.waitForURL(/localhost:3000\/(?!auth)/, { timeout: 90_000, waitUntil: 'commit' }), page.click('#kc-login')]);
}

/** Collects 5xx answers of the gateway seen by the page. */
export function track5xx(page: Page): string[] {
  const failures: string[] = [];
  page.on('response', (r) => {
    if (r.url().includes(':8090/api/') && r.status() >= 500) failures.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });
  return failures;
}

export interface ApiSession {
  email: string;
  token: string;
  userId: string;
  companyId: string;
}

/** Password login (profile `local`). Opaque tokens live ≤ 300 s, so long specs call it again per step. */
export async function apiLogin(request: APIRequestContext, email: string): Promise<ApiSession> {
  const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password: PASSWORD } });
  expect(res.status(), `login ${email}: ${await res.text()}`).toBe(200);
  const body = (await res.json()) as { access_token: string; user: { id: string; companyId?: string; company?: { id: string } } };
  return { email, token: body.access_token, userId: body.user.id, companyId: body.user.companyId ?? body.user.company?.id ?? '' };
}

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

/** Gateway call with the session token; returns status + parsed JSON (or text). Never throws on 4xx/5xx. */
export async function api<T = unknown>(
  request: APIRequestContext,
  session: ApiSession,
  method: Method,
  path: string,
  body?: unknown,
  headers: Record<string, string> = {}
): Promise<{ status: number; body: T; text: string }> {
  const res = await request.fetch(`${API}${path}`, {
    method,
    headers: { Authorization: `Bearer ${session.token}`, ...headers },
    data: body === undefined ? undefined : body,
  });
  const text = await res.text();
  let parsed: unknown = text;
  try {
    parsed = text ? JSON.parse(text) : null;
  } catch {
    // not JSON (PDF, CSV)
  }
  return { status: res.status(), body: parsed as T, text };
}

/** Same as `api`, but asserts a 2xx answer. */
export async function apiOk<T = unknown>(
  request: APIRequestContext,
  session: ApiSession,
  method: Method,
  path: string,
  body?: unknown,
  headers: Record<string, string> = {}
): Promise<T> {
  const r = await api<T>(request, session, method, path, body, headers);
  expect(r.status, `${method} ${path} → ${r.status} ${r.text.slice(0, 400)}`).toBeLessThan(300);
  return r.body;
}

/** Polls `fn` until it returns a truthy value (or the timeout fails the test). */
export async function poll<T>(fn: () => Promise<T | null | undefined | false>, what: string, timeout = 60_000): Promise<T> {
  let last: T | null | undefined | false = null;
  await expect
    .poll(
      async () => {
        last = await fn();
        return Boolean(last);
      },
      { message: what, timeout, intervals: [500, 1_000, 2_000] }
    )
    .toBe(true);
  return last as T;
}

/**
 * RiskPolicy R4 (note 36 §4) rejects new orders with 422 ORDER_RISK_TOO_MANY_UNPAID while the buyer has MAX_UNPAID
 * orders awaiting payment (tier B: 5). Hurtownia Bałtyk is the buyer of every checkout spec and starts with 2 unpaid
 * seed orders (ZAM/2026/11/0005, 0006); on a fresh stand it is tier B, so parallel specs that hold their orders
 * unpaid for a few seconds can push it to the limit. `attempt` is repeated while R4 answers (the server is the only
 * reliable arbiter: a pre-check would race with the other workers); any other answer is returned.
 */
export async function retryWhileAtUnpaidLimit(
  what: string,
  attempt: () => Promise<{ status: number; body: string }>,
  timeout = 120_000
): Promise<{ status: number; body: string; retries: number }> {
  let last = { status: 0, body: '' };
  let retries = 0;
  await poll(
    async () => {
      last = await attempt();
      if (last.status === 422 && last.body.includes('ORDER_RISK_TOO_MANY_UNPAID')) {
        retries++;
        return null;
      }
      return true;
    },
    `${what} (retried while the buyer is at the unpaid-orders limit of RiskPolicy R4)`,
    timeout
  );
  if (retries) test.info().annotations.push({ type: 'risk-R4', description: `${what}: retried ${retries}× (buyer at the unpaid-orders limit)` });
  return { ...last, retries };
}

/** Cancels the given orders as their buyer (best effort: already terminal orders answer 409). */
export async function cancelOrders(request: APIRequestContext, buyerEmail: string, orderIds: string[]): Promise<void> {
  if (!orderIds.length) return;
  const buyer = await apiLogin(request, buyerEmail);
  for (const id of orderIds) {
    await api(request, buyer, 'POST', `/api/v1/orders/${encodeURIComponent(id)}/cancel`, { reason: 'other' });
  }
}

const sessions = new Map<string, { session: ApiSession; at: number }>();

/**
 * Cached `apiLogin` (one Keycloak password grant per user per ~3 min instead of one per poll); retries a failed
 * login a few times, because Keycloak answers 500/timeouts on a loaded laptop.
 */
export async function session(request: APIRequestContext, email: string): Promise<ApiSession> {
  const hit = sessions.get(email);
  if (hit && Date.now() - hit.at < 180_000) return hit.session;
  let lastError: unknown;
  for (let attempt = 0; attempt < 4; attempt++) {
    const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password: PASSWORD }, timeout: 60_000 }).catch((e: unknown) => {
      lastError = e;
      return null;
    });
    if (res?.status() === 200) {
      const body = (await res.json()) as { access_token: string; user: { id: string; companyId?: string } };
      const s = { email, token: body.access_token, userId: body.user.id, companyId: body.user.companyId ?? '' };
      sessions.set(email, { session: s, at: Date.now() });
      return s;
    }
    lastError = res ? `${res.status()} ${await res.text()}` : lastError;
    await new Promise((r) => setTimeout(r, 2_000 * (attempt + 1)));
  }
  throw new Error(`login ${email} failed: ${String(lastError)}`);
}

/** Management ports of the services started by `dev-up.sh` (actuator without token, ADR-021). */
export const MANAGEMENT_PORTS: Record<string, number> = {
  users: 8081,
  orders: 8082,
  inventory: 8083,
  logistic: 8084,
  billing: 8085,
  notification: 8086,
  analytics: 8087,
  rfq: 8088,
  integration: 8089,
};
const MANAGEMENT_HOST = process.env.E2E_MANAGEMENT_HOST ?? 'http://localhost';

/**
 * `dlt_messages_total{topic}` of every service (`/actuator/prometheus`, platform-commons, pre-registered per consumed
 * topic): records parked in `<topic>.DLT` after retries, keyed `service/topic`. The Kafka-free evidence of "no message
 * in *.DLT" — a spec compares two snapshots, because the shared stand may carry DLT records of earlier runs.
 */
export async function dltTotals(request: APIRequestContext): Promise<Record<string, number>> {
  const totals: Record<string, number> = {};
  for (const [service, port] of Object.entries(MANAGEMENT_PORTS)) {
    const res = await request.get(`${MANAGEMENT_HOST}:${port}/actuator/prometheus`, { timeout: 15_000 });
    expect(res.status(), `${service} /actuator/prometheus`).toBe(200);
    for (const line of (await res.text()).split('\n')) {
      const m = /^dlt_messages_total\{([^}]*)\}\s+([0-9.eE+-]+)/.exec(line);
      if (!m) continue;
      const topic = /topic="([^"]+)"/.exec(m[1]!)?.[1] ?? '?';
      totals[`${service}/${topic}`] = Number(m[2]);
    }
  }
  return totals;
}

/** Keys whose DLT counter grew between two snapshots (`{ "billing/order-events": 1 }`). */
export function dltGrowth(before: Record<string, number>, after: Record<string, number>): Record<string, number> {
  const grown: Record<string, number> = {};
  for (const [key, value] of Object.entries(after)) {
    const delta = value - (before[key] ?? 0);
    if (delta > 0) grown[key] = delta;
  }
  return grown;
}

interface StockLevelRow {
  productName: string;
  gtin?: string;
  warehouseCode: string;
  onHand: number;
  reserved: number;
  blocked: number;
  batches: { batchNo: string; expiresAt: string | null; onHand: number; blocked: number }[];
}

/**
 * Precondition of a spec whose route depends on WHERE an order is sourced: the Allocator (inventory, ADR-010) takes
 * the nearest warehouse that covers the whole order, so once earlier runs have consumed a warehouse below the ordered
 * quantity (every pick-up books a WZ) the order silently moves to another warehouse and the planned geography changes
 * (E2E-01 on 2026-11-27: WAW1 drained to 40 < 50 → SZC1 → Katowice, beyond any solo day). Tops the warehouse up to
 * `minAvailable` with a PZ into its latest-expiring batch (same batch no. and expiry: FEFO order unchanged), as the
 * seller's warehouse operator. Returns the quantity received (0 when the stock already sufficed).
 */
export async function ensureStock(
  request: APIRequestContext,
  warehouseEmail: string,
  stock: { productName: string; warehouseCode: string; minAvailable: number; unitPrice: string; spec: string }
): Promise<number> {
  const wh = await apiLogin(request, warehouseEmail);
  const levels = await apiOk<StockLevelRow[]>(request, wh, 'GET', '/api/v1/inventory/stock-levels');
  const level = levels.find((l) => l.productName === stock.productName && l.warehouseCode === stock.warehouseCode);
  expect(level, `${stock.productName} is stocked in ${stock.warehouseCode}`).toBeTruthy();
  const available = level!.onHand - level!.reserved - level!.blocked;
  if (available >= stock.minAvailable) return 0;
  const batch = [...level!.batches].sort((a, b) => (b.expiresAt ?? '9999').localeCompare(a.expiresAt ?? '9999'))[0];
  expect(batch, `${stock.productName} has a batch in ${stock.warehouseCode}`).toBeTruthy();
  const quantity = stock.minAvailable - available;
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
  await apiOk(request, wh, 'POST', '/api/v1/inventory/documents', {
    type: 'PZ',
    warehouseCode: stock.warehouseCode,
    supplierName: 'E2E stand replenishment',
    supplierDocNo: `${stock.spec}-${Date.now()}`,
    date: today,
    note: `${stock.spec}: precondition stock of ${stock.productName} in ${stock.warehouseCode}`,
    lines: [{
      productName: stock.productName,
      gtin: level!.gtin,
      batchNo: batch!.batchNo,
      expiresAt: batch!.expiresAt ?? undefined,
      quantity,
      price: stock.unitPrice,
    }],
    costs: [],
  });
  return quantity;
}

// ---------------------------------------------------------------------------------------------- order → trip helpers
// Used by E2E-05 / E2E-09 (warehouse cycle); E2E-01 and E2E-07 keep their own copies.

export interface StopShipment {
  orderNumber: string;
  shipmentNumber: string;
}
export interface PlanTrip {
  id: string;
  date?: string;
  vehicleType: string;
  plate: string;
  driver?: string | null;
  runId?: string | null;
  status?: string;
  stops: { kind: string; status?: string; windowFrom?: string; windowTo?: string; eta?: string; shipments?: StopShipment[] }[];
}
export interface PlanningRun {
  id: string;
  date: string;
  status: string;
  matrixSource?: string;
  trips?: PlanTrip[];
  error?: string;
}
export interface DriverStop {
  id: string;
  type: string;
  status: string;
  shipments?: StopShipment[];
  units?: { sscc: string; scanned: boolean }[];
  seal?: { number: string; photos: number; recordedAt: string } | null;
  pod?: { signerName: string; photos: number } | null;
}
export interface DriverTrip {
  id: string;
  number: string;
  status: string;
  stops: DriverStop[];
}

/** Driver app event (offline-queue shape) as driver@nexlify.pl on the given trip; returns the driver view. */
export async function driverEvent(
  request: APIRequestContext,
  tripNumber: string,
  type: string,
  payload: Record<string, unknown>,
  prefix = 'e2e'
): Promise<DriverTrip> {
  const driver = await session(request, 'driver@nexlify.pl');
  const r = await apiOk<{ trip: DriverTrip }>(request, driver, 'POST', `/api/v1/logistics/driver/trips/${encodeURIComponent(tripNumber)}/events`, {
    id: `${prefix}-${type}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    tripId: tripNumber,
    payload,
  });
  return r.trip;
}

/** Books the open rest of every invoice of the order by bank transfer (GOODS → seller finance, TRANSPORT → platform). */
export async function payByTransfer(
  request: APIRequestContext,
  invoices: { id: string; number: string; kind: string; gross: string; paid: string }[],
  sellerFinance: string,
  spec: string
): Promise<void> {
  const bookedAt = new Date().toISOString().slice(0, 10);
  for (const inv of invoices) {
    const rest = Math.round(Number(inv.gross) * 100) - Math.round(Number(inv.paid) * 100);
    if (rest <= 0) continue;
    const booker = await session(request, inv.kind === 'GOODS' ? sellerFinance : 'finance@nexlify.pl');
    await apiOk(request, booker, 'POST', `/api/v1/billing/invoices/${encodeURIComponent(inv.id)}/payments`, {
      invoiceId: inv.id,
      amount: (rest / 100).toFixed(2),
      bookedAt,
      reference: `${spec} ${inv.number}`,
    });
  }
}

/**
 * The trip that carries `shipmentNumber` on `date`: an existing trip (another lane's approved run may already have
 * planned it), else a planning run of that day — started here, or the open one another lane queued — computed and
 * approved. A proposed run without the shipment (it was not ready yet when the run started) is rejected and retried.
 */
export async function tripFor(request: APIRequestContext, date: string, shipmentNumber: string, spec: string): Promise<{ trip: PlanTrip; runId: string | null; plannedHere: boolean }> {
  const has = (t: PlanTrip) => t.stops.some((st) => st.shipments?.some((sh) => sh.shipmentNumber === shipmentNumber));
  const open = ['QUEUED', 'MATRIX', 'SOLVING', 'PROPOSED'];
  for (let attempt = 0; attempt < 4; attempt++) {
    const planner = await session(request, 'planner@nexlify.pl');
    const existing = (await apiOk<PlanTrip[]>(request, planner, 'GET', '/api/v1/logistics/trips')).find(has);
    if (existing) return { trip: existing, runId: existing.runId ?? null, plannedHere: false };
    const started = await api<PlanningRun & { code?: string }>(request, planner, 'POST', '/api/v1/logistics/planning/runs', { date });
    let runId: string;
    if (started.status < 300) {
      runId = started.body.id;
    } else {
      expect(started.body.code, `start run ${date}: ${started.text.slice(0, 300)}`).toBe('PLANNING_RUN_EXISTS');
      const runs = await apiOk<PlanningRun[]>(request, planner, 'GET', '/api/v1/logistics/planning/runs');
      const queued = runs.find((r) => r.date === date && open.includes(r.status));
      if (!queued) continue; // finished meanwhile → look for the trip again
      runId = queued.id;
    }
    const run = await poll(async () => {
      const r = await api<PlanningRun>(request, await session(request, 'planner@nexlify.pl'), 'GET', `/api/v1/logistics/planning/runs/${runId}`);
      return r.status === 200 && ['PROPOSED', 'FAILED', 'APPROVED', 'REJECTED'].includes(r.body.status) ? r.body : null;
    }, `planning run ${runId} computed`, 180_000);
    expect(run.status, `run ${runId}: ${run.error ?? ''}`).not.toBe('FAILED');
    const ours = (run.trips ?? []).find(has);
    if (run.status === 'PROPOSED' && ours) {
      await apiOk(request, await session(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/approve`);
      return { trip: ours, runId, plannedHere: true };
    }
    if (run.status === 'PROPOSED') {
      await api(request, await session(request, 'planner@nexlify.pl'), 'POST', `/api/v1/logistics/planning/runs/${runId}/reject`, { reason: 'OTHER', comment: `${spec}: run without the shipment of this test` });
    }
  }
  throw new Error(`no trip of ${date} with ${shipmentNumber}`);
}
