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

/**
 * SSO sign-in that tolerates a loaded dev machine: the login screen gives Keycloak 4 s for its discovery document
 * (else "Spróbuj ponownie"), and the code exchange on /auth/callback (users → Keycloak → Redis) can take > 30 s.
 * Waits for the URL to commit instead of the `load` event of the landing page.
 */
export async function ssoLogin(page: Page, email: string): Promise<void> {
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
  await page.fill('#password', PASSWORD);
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
