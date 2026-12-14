// PERF-HPA (vault note 04 NFR-002 part 2, note 19 §9): catalog reads only (inventory) at a rate that pushes the
// inventory pods over the HPA target (CPU 70 % of the 150m request) — the HPA must scale 2 → 4 under the load and
// back to 2 after it, with no failed request. Watch it next to the run:
//   kubectl -n nexlify get hpa inventory -w   /   kubectl -n nexlify get deploy inventory -w
//
//   BASE_URL=http://api.nexlify.localhost:8880 k6 run perf/hpa.js          # 30 s ramp + 3.5 min at RATE (100 req/s)
//   RATE=150 BASE_URL=… k6 run perf/hpa.js       (100 req/s ≈ 1.3 CPU on inventory: 2 pods → ≈ 420 % of the request)
//
// The stand's gateway keeps the spec rate limit (20 req/s, burst 40 per user, note 31 §4), so the load is spread
// over READERS accounts (seed users of every company, password Demo1234!; any authenticated user may read the
// catalog): 12 accounts × 20 req/s = 240 req/s without a 429. Password login must be on (`alerts-synthetic.sh login on`).
import { check } from 'k6';
import { get, login, pick, CATALOG_QUERIES } from './lib/common.js';

const RATE = Number(__ENV.RATE || 100);
const READERS = (__ENV.READERS || [
  'admin@baltyk.pl', 'finance@baltyk.pl', 'admin@megatrade.pl', 'purchaser@megatrade.pl', 'sales@megatrade.pl',
  'warehouse@megatrade.pl', 'admin@agropol.pl', 'sales@agropol.pl', 'warehouse@agropol.pl', 'supervisor@agropol.pl',
  'finance@agropol.pl', 'catalog@nexlify.pl',
].join(',')).split(',').map((s) => s.trim()).filter(Boolean);

export const options = {
  scenarios: {
    catalog: {
      executor: 'ramping-arrival-rate', startRate: 20, timeUnit: '1s',
      preAllocatedVUs: Number(__ENV.VUS || 80), maxVUs: Number(__ENV.MAX_VUS || 200),
      stages: [
        { target: RATE, duration: __ENV.RAMP || '30s' },
        { target: RATE, duration: __ENV.HOLD || '3m30s' },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{type:read}': ['max>=0'], // informational
    'http_reqs{status:429}': ['count>=0'],
  },
  setupTimeout: '2m',
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const sessions = READERS.map(login);
  const cat = get(sessions[0].token, '/catalog/master-products', 'setup', 'setup catalog').json();
  const productIds = (cat.items || []).filter((p) => p.status === 'ACTIVE').map((p) => p.id);
  return { sessions, productIds, startedAt: Date.now() };
}

// A random account per iteration: every account carries ≈ RATE / N req/s (the per-user bucket of the gateway; the
// burst of 40 absorbs the jitter). The run (4 min) stays inside the 300-s life of the setup() tokens on purpose: a
// first version re-logged in per VU after 4 min, and 200 VUs × 12 accounts of password grants (429 / Keycloak
// timeouts on /auth/login) were 1 714 of its 1 732 failed requests — load on users/Keycloak, not on inventory.
export default function (data) {
  const s = pick(data.sessions);
  const r = data.productIds.length && Math.random() < 0.3
    ? get(s.token, `/catalog/master-products/${pick(data.productIds)}`, 'read', 'GET /catalog/master-products/{id}')
    : get(s.token, `/catalog/master-products${pick(CATALOG_QUERIES)}`, 'read', 'GET /catalog/master-products');
  check(r, { 'catalog 200': (x) => x.status === 200 });
}
