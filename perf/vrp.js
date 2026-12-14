// PERF-VRP (vault note 16 §6, NFR-009): planning runs (matrix + jsprit) through the public planner API,
// one CSV row per run: runId, date, shipments, trips, solveMillis, wallMillis, savingsPct, avgFill, matrixSource.
//
//   DATES=2026-11-27 RUNS=10 ./.bin/k6 run perf/vrp.js     # start → wait PROPOSED → reject (pool stays), ×RUNS
//   RUN_IDS=1188,1192 ./.bin/k6 run perf/vrp.js            # read-only: metrics of finished runs
//
// A run plans the READY_FOR_PLANNING pool of a date of the planner's carrier; the API cannot create shipments
// (they come from ShipmentReady events), so 25/50/100-shipment pools must exist on those dates (README §Data).
// Each started run is rejected afterwards (reason OTHER) so the pool stays unplanned for the next repetition.
// All work happens in setup() so handleSummary() can write the CSV (perf/results/vrp-<ts>.csv).
import http from 'k6/http';
import { sleep } from 'k6';
import { API, auth, login, uuid } from './lib/common.js';

const PLANNER = __ENV.PLANNER || 'planner@nexlify.pl';
const DATES = (__ENV.DATES || '').split(',').filter(Boolean);
const RUN_IDS = (__ENV.RUN_IDS || '').split(',').filter(Boolean);
const RUNS = Number(__ENV.RUNS || 10);
const POLL_TIMEOUT_S = Number(__ENV.POLL_TIMEOUT_S || 600);
const KEEP = __ENV.KEEP === '1';

export const options = {
  scenarios: { noop: { executor: 'shared-iterations', vus: 1, iterations: 1 } },
  setupTimeout: __ENV.SETUP_TIMEOUT || '60m',
};

function call(method, path, token, body) {
  const params = { headers: auth(token, { 'Idempotency-Key': uuid() }), tags: { type: 'vrp' },
    responseCallback: http.expectedStatuses({ min: 200, max: 499 }) };
  return method === 'GET' ? http.get(`${API}${path}`, params)
    : http.request(method, `${API}${path}`, body === undefined ? null : JSON.stringify(body), params);
}

function metrics(run, wallMillis) {
  const trips = run.trips || [];
  const cost = trips.reduce((a, t) => a + (t.cost || 0), 0);
  const fills = trips.map((t) => Math.max(
    t.weightCapacityKg ? t.weightKg / t.weightCapacityKg : 0, t.ldmCapacity ? t.ldm / t.ldmCapacity : 0));
  const solveMillis = run.computedAt ? Date.parse(run.computedAt) - Date.parse(run.createdAt) : null;
  return {
    runId: run.id, date: run.date, status: run.status, shipments: run.shipmentsCount, trips: trips.length,
    unassigned: (run.unassigned || []).length, solveMillis, wallMillis: wallMillis === undefined ? '' : wallMillis,
    soloCost: run.soloCost, planCost: Math.round(cost * 100) / 100,
    savingsPct: run.soloCost > 0 ? Math.round(((run.soloCost - cost) / run.soloCost) * 10000) / 100 : '',
    avgFill: fills.length ? Math.round((fills.reduce((a, b) => a + b, 0) / fills.length) * 1000) / 1000 : '',
    matrixSource: run.matrixSource, error: run.error || '',
  };
}

/** The planner session outlives no 5-minute run sequence (opaque token ≤ 300 s): a fresh login per run. */
function planOnce(date) {
  const { token } = login(PLANNER);
  const t0 = Date.now();
  const start = call('POST', '/logistics/planning/runs', token, { date });
  if (start.status !== 200) {
    return { date, status: `HTTP_${start.status}`, error: String(start.body).slice(0, 160).replace(/[\n,]/g, ' ') };
  }
  const id = start.json('id');
  let run = start.json();
  while (['QUEUED', 'MATRIX', 'SOLVING'].includes(run.status) && Date.now() - t0 < POLL_TIMEOUT_S * 1000) {
    sleep(0.25);
    const r = call('GET', `/logistics/planning/runs/${id}`, token);
    if (r.status === 200) run = r.json();
  }
  const row = metrics(run, Date.now() - t0);
  if (!KEEP && run.status === 'PROPOSED') {
    call('POST', `/logistics/planning/runs/${id}/reject`, token, { reason: 'OTHER', comment: 'PERF-VRP repetition' });
  }
  return row;
}

export function setup() {
  const { token } = login(PLANNER);
  const rows = [];
  for (const id of RUN_IDS) {
    const r = call('GET', `/logistics/planning/runs/${id}`, token);
    rows.push(r.status === 200 ? metrics(r.json()) : { runId: id, status: `HTTP_${r.status}` });
  }
  for (const date of DATES) {
    for (let i = 0; i < RUNS; i++) {
      const row = planOnce(date);
      row.repetition = i + 1;
      rows.push(row);
      console.log(`VRP ${JSON.stringify(row)}`);
      if (String(row.status).startsWith('HTTP_')) break; // e.g. 409 PLANNING_RUN_EXISTS / 422 POOL_EMPTY
    }
  }
  return { rows };
}

export default function () {}

const COLS = ['runId', 'date', 'repetition', 'status', 'shipments', 'trips', 'unassigned', 'solveMillis', 'wallMillis',
  'soloCost', 'planCost', 'savingsPct', 'avgFill', 'matrixSource', 'error'];

export function handleSummary(data) {
  const rows = (data.setup_data && data.setup_data.rows) || [];
  const csv = [COLS.join(',')].concat(rows.map((r) => COLS.map((c) => (r[c] === undefined ? '' : r[c])).join(',')))
    .join('\n') + '\n';
  const file = __ENV.CSV || `perf/results/vrp-${new Date().toISOString().replace(/[:.]/g, '-')}.csv`;
  return { [file]: csv, stdout: csv };
}
