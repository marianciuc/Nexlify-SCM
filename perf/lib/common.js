// Shared helpers for the k6 scenarios (vault note 16 §6). Gateway only: every call goes through BASE_URL/api/v1.
import http from 'k6/http';
import { check, fail } from 'k6';

export const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8090').replace(/\/$/, '');
export const API = `${BASE_URL}/api/v1`;
export const PASSWORD = __ENV.PASSWORD || 'Demo1234!';

/**
 * Buyer accounts of the `local` seed (backend/README.md): the two BUY companies. purchaser@baltyk.pl is left out by
 * default because the Playwright E2E specs use it — teardown() cancels open orders of the load buyers, so a parallel
 * E2E run must not share an account with them.
 */
export const BUYERS = (__ENV.BUYERS || 'admin@baltyk.pl,purchaser@megatrade.pl,admin@megatrade.pl')
  .split(',').map((s) => s.trim()).filter(Boolean);

/**
 * Opaque access tokens live ≤ 300 s; a VU re-logs in after this age (tagged type:auth, not in the thresholds).
 * The age is jittered per VU and account (120–270 s): with one fixed age every VU re-logged in within the same second
 * (≈ VUs × buyers Keycloak password grants at t = 240 s), a thundering herd no real client population produces.
 */
const TOKEN_MIN_AGE_MS = 120_000;
const TOKEN_MAX_AGE_MS = 270_000;
const tokenAge = {};
function maxAgeOf(email) {
  if (!(email in tokenAge)) tokenAge[email] = TOKEN_MIN_AGE_MS + Math.random() * (TOKEN_MAX_AGE_MS - TOKEN_MIN_AGE_MS);
  return tokenAge[email];
}

export function uuid() {
  // RFC 4122 v4 from Math.random — good enough for Idempotency-Key.
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function login(email) {
  const res = http.post(`${API}/auth/login`, JSON.stringify({ email, password: PASSWORD }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { type: 'auth', name: 'POST /auth/login' },
  });
  if (!check(res, { 'login 200': (r) => r.status === 200 })) {
    fail(`login ${email} → ${res.status} ${res.body && res.body.slice(0, 200)} (password login needs profile local/test)`);
  }
  const body = res.json();
  return { email, token: body.access_token, companyId: body.user && body.user.companyId, at: Date.now() };
}

/** Per-VU cache: starts from the setup() sessions, re-logs in when they get old (5-minute runs). */
const vuSessions = {};
export function session(setupSession) {
  const cached = vuSessions[setupSession.email] || setupSession;
  if (Date.now() - cached.at < maxAgeOf(setupSession.email)) return cached;
  const fresh = Object.assign({}, setupSession, login(setupSession.email));
  vuSessions[setupSession.email] = fresh;
  return fresh;
}

export function auth(token, extra) {
  return Object.assign({ Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, extra || {});
}

export function get(token, path, type, name, params) {
  return http.get(`${API}${path}`, Object.assign({ headers: auth(token), tags: { type, name } }, params || {}));
}

export function post(token, path, body, type, name, params) {
  return http.post(`${API}${path}`, JSON.stringify(body), Object.assign({
    headers: auth(token, { 'Idempotency-Key': uuid() }),
    tags: { type, name },
  }, params || {}));
}

export function pick(arr) {
  return arr[Math.floor(Math.random() * arr.length)];
}

/** Catalog queries a buyer screen sends (search, category facet, sort). */
export const CATALOG_QUERIES = [
  '', '?q=paleta', '?q=folia', '?q=naw%C3%B3z', '?sort=priceAsc', '?sort=priceDesc', '?availability=now',
];

/** Read mix used by PERF-API (catalog 70 : orders 20 → 7:2) and PERF-ROLL. */
export function readCatalog(s, productIds) {
  if (productIds.length && Math.random() < 0.4) {
    const r = get(s.token, `/catalog/master-products/${pick(productIds)}`, 'read', 'GET /catalog/master-products/{id}');
    check(r, { 'product 200': (x) => x.status === 200 });
    return r;
  }
  const r = get(s.token, `/catalog/master-products${pick(CATALOG_QUERIES)}`, 'read', 'GET /catalog/master-products');
  check(r, { 'catalog 200': (x) => x.status === 200 });
  return r;
}

export function readOrders(s, orderIds) {
  const ids = orderIds[s.email] || [];
  if (ids.length && Math.random() < 0.5) {
    const r = get(s.token, `/orders/${pick(ids)}`, 'read', 'GET /orders/{id}');
    check(r, { 'order 200': (x) => x.status === 200 });
    return r;
  }
  const r = get(s.token, '/orders?role=buyer', 'read', 'GET /orders?role=buyer');
  check(r, { 'orders 200': (x) => x.status === 200 });
  return r;
}

/** setup() helper: sessions for all buyers + ids for the detail reads. */
export function prepareReads() {
  const sessions = BUYERS.map(login);
  const cat = get(sessions[0].token, '/catalog/master-products', 'setup', 'setup catalog').json();
  const products = (cat.items || []).filter((p) => p.status === 'ACTIVE');
  const orderIds = {};
  for (const s of sessions) {
    const list = get(s.token, '/orders?role=buyer', 'setup', 'setup orders').json();
    orderIds[s.email] = (Array.isArray(list) ? list : list.content || []).slice(0, 20).map((o) => o.id);
  }
  return { sessions, products, productIds: products.map((p) => p.id), orderIds };
}
