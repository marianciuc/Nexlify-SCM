// PERF-API (vault note 16 §6, NFR-001): 50 RPS for 5 min — 70 % catalog reads, 20 % order reads, 10 % checkout.
//   ./.bin/k6 run perf/api.js                                  # full run (5 min)
//   RATE=50 DURATION=30s ./.bin/k6 run perf/api.js            # smoke
// Every checkout is cancelled right away (order still SUBMITTED), so the buyer never collects unpaid orders
// (checkout risk rule R4); teardown() cancels whatever an interrupted iteration left behind.
import { check, sleep } from 'k6';
import http from 'k6/http';
import { Counter } from 'k6/metrics';
import {
  API, auth, get, pick, post, prepareReads, readCatalog, readOrders, session, uuid,
} from './lib/common.js';

const RATE = Number(__ENV.RATE || 50);
const DURATION = __ENV.DURATION || '5m';
const CHECKOUT_SHARE = Number(__ENV.CHECKOUT_SHARE || 0.10);
const ORDERS_SHARE = Number(__ENV.ORDERS_SHARE || 0.20);

const ordersPlaced = new Counter('orders_placed');
const ordersCancelled = new Counter('orders_cancelled');
const checkoutRejected = new Counter('checkout_rejected');

export const options = {
  scenarios: {
    mix: {
      executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: Number(__ENV.VUS || 60), maxVUs: Number(__ENV.MAX_VUS || 120),
    },
  },
  thresholds: {
    'http_req_duration{type:read}': ['p(95)<300'],
    'http_req_duration{type:checkout}': ['p(95)<800'],
    http_req_failed: ['rate<0.01'],
    // informational per-endpoint sub-metrics (always pass) so the summary shows where the time goes
    'http_req_duration{name:GET /catalog/master-products}': ['max>=0'],
    'http_req_duration{name:GET /catalog/master-products/{id}}': ['max>=0'],
    'http_req_duration{name:GET /orders?role=buyer}': ['max>=0'],
    'http_req_duration{name:GET /orders/{id}}': ['max>=0'],
    'http_req_duration{type:quote}': ['max>=0'],
    'http_req_duration{type:cancel}': ['max>=0'],
    'http_req_failed{type:quote}': ['rate>=0'],
  },
  setupTimeout: '2m',
  teardownTimeout: '3m',
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

/** Offers a buyer may order: active, in stock, not sold by the buyer's own company. */
function checkoutOffers(products) {
  const offers = [];
  for (const p of products) {
    for (const o of p.offers || []) {
      const qty = Math.max(o.moq || 1, o.step || 1);
      if (o.status === 'ACTIVE' && (o.stock || 0) >= qty * 20) offers.push({ id: o.id, sellerId: o.seller.id, qty });
    }
  }
  return offers;
}

export function setup() {
  const data = prepareReads();
  data.startedAt = new Date().toISOString();
  data.offers = checkoutOffers(data.products);
  data.locations = {};
  for (const s of data.sessions) {
    const locs = get(s.token, '/companies/me/locations', 'setup', 'setup locations').json();
    const usable = (locs || []).filter((l) => l.hasGeo);
    data.locations[s.email] = (usable.find((l) => l.kind === 'DEFAULT') || usable[0] || {}).id;
  }
  if (!data.offers.length) throw new Error('no orderable offers in the catalog');
  return data;
}

function cancel(s, orderId) {
  // A fresh order is SUBMITTED (cancellable); 409 = the saga moved it meanwhile — retried, then left to teardown.
  for (let i = 0; i < 5; i++) {
    if (i) sleep(1);
    const r = http.post(`${API}/orders/${orderId}/cancel`, JSON.stringify({ reason: 'other' }), {
      headers: auth(s.token, { 'Idempotency-Key': uuid() }),
      tags: { type: 'cancel', name: 'POST /orders/{id}/cancel' },
      responseCallback: http.expectedStatuses(200, 409),
    });
    if (r.status === 200) { ordersCancelled.add(1); return true; }
  }
  return false;
}

function checkout(s, data) {
  const locationId = data.locations[s.email];
  const own = s.companyId;
  const offer = pick(data.offers.filter((o) => o.sellerId !== own));
  const lines = [{ offerId: offer.id, quantity: offer.qty }];
  const q = post(s.token, '/checkout/quote', { locationId, lines }, 'quote', 'POST /checkout/quote');
  if (!check(q, { 'quote 200': (r) => r.status === 200 })) {
    checkoutRejected.add(1, { status: String(q.status), step: 'quote' });
    if (__ENV.DEBUG) console.warn(`quote ${q.status} ${String(q.body).slice(0, 200)}`);
    return;
  }
  const quotes = q.json('quotes') || [];
  const windows = {};
  for (const x of quotes) windows[x.sellerId] = x.defaultWindowId;
  const res = post(s.token, '/checkout', {
    locationId, lines, windows, quoteIds: quotes.map((x) => x.quoteId), acceptChangedQuote: true,
  }, 'checkout', 'POST /checkout');
  if (!check(res, { 'checkout 201': (r) => r.status === 201 || r.status === 200 })) {
    checkoutRejected.add(1, { status: String(res.status) });
    return;
  }
  for (const o of res.json('orders') || []) {
    ordersPlaced.add(1);
    cancel(s, o.id);
  }
}

export default function (data) {
  const s = session(pick(data.sessions));
  const x = Math.random();
  if (x < CHECKOUT_SHARE) checkout(s, data);
  else if (x < CHECKOUT_SHARE + ORDERS_SHARE) readOrders(s, data.orderIds);
  else readCatalog(s, data.productIds);
}

/** Safety net: cancel every order of this run that is still open (placed after setup, by our buyers). */
export function teardown(data) {
  const open = ['DRAFT', 'SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED'];
  let left = 0;
  for (const s0 of data.sessions) {
    const s = session(s0);
    const list = get(s.token, '/orders?role=buyer', 'setup', 'teardown orders').json() || [];
    for (const o of list) {
      if (o.placedBy === s.email && o.placedAt >= data.startedAt && open.includes(o.status)) {
        const r = http.post(`${API}/orders/${o.id}/cancel`, JSON.stringify({ reason: 'other' }), {
          headers: auth(s.token, { 'Idempotency-Key': uuid() }), tags: { type: 'setup', name: 'teardown cancel' },
          responseCallback: http.expectedStatuses(200, 409),
        });
        if (r.status !== 200) left++;
      }
    }
  }
  if (left) console.warn(`teardown: ${left} order(s) of this run could not be cancelled`);
}
