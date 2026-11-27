// PERF-ROLL (vault note 16 §6, NFR-002): 20 RPS of reads while orders and inventory are restarted —
// no request may fail. On k3d, start the restart while the test runs (see README):
//   ./.bin/k6 run perf/roll.js &  sleep 20 && kubectl rollout restart deploy/orders deploy/inventory
// Locally (dev-up.sh, single JVM per service) there is no rolling restart: run it as a smoke only.
import { prepareReads, readCatalog, readOrders, session, pick } from './lib/common.js';

export const options = {
  scenarios: {
    reads: {
      executor: 'constant-arrival-rate', rate: Number(__ENV.RATE || 20), timeUnit: '1s',
      duration: __ENV.DURATION || '3m', preAllocatedVUs: Number(__ENV.VUS || 30), maxVUs: Number(__ENV.MAX_VUS || 60),
    },
  },
  thresholds: {
    http_req_failed: ['rate==0'],
    'http_req_duration{type:read}': ['max>=0'], // informational
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  return prepareReads();
}

export default function (data) {
  const s = session(pick(data.sessions));
  // 70 : 20 → catalog (inventory) and orders reads, the two services that are restarted
  if (Math.random() < 0.78) readCatalog(s, data.productIds);
  else readOrders(s, data.orderIds);
}
