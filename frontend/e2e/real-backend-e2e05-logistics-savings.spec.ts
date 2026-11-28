import { expect, test, type APIRequestContext } from '@playwright/test';

import { apiOk, AFTER_RELOAD, poll, realBackendOnly, session as apiLogin, ssoLogin, track5xx } from './real-backend-helpers';

/**
 * E2E-05 "logistics savings / consolidation report" (flow 45, SCR-401 `/logistics/reports`) against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e05-logistics-savings.spec.ts
 *
 * The savings view of the vault (`/logistics/savings`, note 13 `GET /analytics/logistics/savings`) is served on the
 * stand by logistic: `GET /api/v1/logistics/reports?month=` (OperationsService.report) and the screen SCR-401
 * "Raporty logistyki". The spec recomputes the report from the planning runs of the month
 * (`GET /api/v1/logistics/planning/runs`, seeded + approved by earlier runs) and checks:
 *   1. the report lists exactly the approved runs of the month (GraphHopper runs always; FALLBACK runs only when the
 *      stand counts them, ADR-013), each with cost + savings = its solo cost;
 *   2. savings = Σ solo − Σ plan = Σ savings per run, savingsShare = savings / Σ solo, `runs` = their count, and the
 *      cost series of the month carries the same Σ plan / Σ solo;
 *   3. the UI shows the same savings (KPI "Oszczędność vs kursy solo"), the run count and the run rows.
 */
realBackendOnly();

const PLANNER = 'planner@nexlify.pl';

interface ReportRun {
  id: string;
  number: number;
  date: string;
  trips: number;
  shipments: number;
  cost: number;
  savings: number;
}
interface LogisticsReport {
  month: string;
  savings: number | null;
  savingsShare: number | null;
  runs: number;
  trips: number;
  costSeries: { month: string; plan: number; solo: number }[];
  runsList: ReportRun[];
}
interface PlanningRun {
  id: string;
  number: number;
  date: string;
  status: string;
  matrixSource: string;
  soloCost: number;
}

/** Same months as the screen's picker (`reportMonths`: current month first, 6 months, local time of this machine). */
function reportMonths(now = new Date()): string[] {
  return Array.from({ length: 6 }, (_, i) => {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  });
}

/** Picker label of a month (`Listopad 2026`), matched case-insensitively. */
function monthTitle(month: string): RegExp {
  const label = new Intl.DateTimeFormat('pl-PL', { month: 'long', year: 'numeric' }).format(new Date(`${month}-15T12:00:00`));
  return new RegExp(`^${label}$`, 'i');
}

const near = (actual: number, expected: number, eps: number, what: string) =>
  expect(Math.abs(actual - expected), `${what}: ${actual} vs ${expected}`).toBeLessThanOrEqual(eps);

/** `7524.32` → /7\s?524,32\s?zł/ (pl-PL groups with a (narrow) no-break space; trimZeros drops ",00"). */
function moneyPattern(value: number): RegExp {
  const [int, frac] = value.toFixed(2).split('.') as [string, string];
  const grouped = int.replace(/\B(?=(\d{3})+(?!\d))/g, '\\s?');
  return new RegExp(`${grouped}${frac === '00' ? '(,00)?' : `,${frac}`}\\s?zł`);
}

/** Report + runs read back to back; repeated until both describe the same set (another run may be approved meanwhile). */
async function consistentSnapshot(request: APIRequestContext, month: string): Promise<{ report: LogisticsReport; runs: PlanningRun[] }> {
  return poll(
    async () => {
      const planner = await apiLogin(request, PLANNER);
      const before = await apiOk<LogisticsReport>(request, planner, 'GET', `/api/v1/logistics/reports?month=${month}`);
      const runs = await apiOk<PlanningRun[]>(request, planner, 'GET', '/api/v1/logistics/planning/runs');
      const after = await apiOk<LogisticsReport>(request, planner, 'GET', `/api/v1/logistics/reports?month=${month}`);
      return JSON.stringify(before) === JSON.stringify(after) ? { report: after, runs } : null;
    },
    'stable report snapshot',
    60_000
  );
}

test('E2E-05: savings report = Σ solo − Σ plan of the approved runs of the month, shown on SCR-401', async ({ page, request }) => {
  test.setTimeout(240_000);
  const failures = track5xx(page);
  // The month of the report: the current one, or — early in a month on a fresh stand, before any run of it was
  // approved — the latest month of the screen's picker with approved runs (the seed approves one 6 days back).
  const months = reportMonths();
  const allRuns = await apiOk<PlanningRun[]>(request, await apiLogin(request, PLANNER), 'GET', '/api/v1/logistics/planning/runs');
  const month = months.find((m) => allRuns.some((r) => r.status === 'APPROVED' && r.date.startsWith(m))) ?? months[0]!;
  if (month !== months[0]) test.info().annotations.push({ type: 'note', description: `no approved run in ${months[0]} yet: report of ${month}` });
  const { report, runs } = await consistentSnapshot(request, month);

  // 1. The report covers exactly the approved runs of the month.
  expect(report.month).toBe(month);
  expect(report.savings, 'seeded / approved runs of the month give a saving').not.toBeNull();
  expect(report.runsList.length, 'approved runs in the month').toBeGreaterThan(0);
  const approvedOfMonth = runs.filter((r) => r.status === 'APPROVED' && r.date.startsWith(month));
  const byId = new Map(approvedOfMonth.map((r) => [String(r.id), r]));
  for (const row of report.runsList) {
    const run = byId.get(row.id);
    expect(run, `report run ${row.id} is an APPROVED run of ${month}`).toBeTruthy();
    expect(row.date).toBe(run!.date);
    near(row.cost + row.savings, run!.soloCost, 0.02, `run ${row.id}: cost + savings = solo cost`);
    // An approved run keeps its row when its orders are cancelled later (their trips are CANCELLED and not counted),
    // e.g. after an aborted E2E-01/E2E-07 cleaned up: 0 trips is valid history, the cost basis stays.
    expect(row.trips).toBeGreaterThanOrEqual(0);
    expect(row.shipments).toBeGreaterThanOrEqual(row.trips);
  }
  const tripless = report.runsList.filter((r) => r.trips === 0).map((r) => r.number);
  if (tripless.length) test.info().annotations.push({ type: 'note', description: `approved runs without active trips: ${tripless.join(', ')}` });
  const listed = new Set(report.runsList.map((r) => r.id));
  for (const run of approvedOfMonth.filter((r) => r.matrixSource === 'GRAPHHOPPER')) {
    expect(listed.has(String(run.id)), `GraphHopper run ${run.id} counted`).toBe(true);
  }
  // Runs approved before the consistent-basis fix may cost more than their solo trips (FALLBACK run 1188, 8 shipments,
  // plan 3856.43 > solo 3472.41: solo priced a TRUCK from SZC1, where only SEMIs are based, and the plan paid idle
  // waiting before the first window). The report keeps such history with a negative saving, so only the month
  // aggregate must be positive; new runs are guarded (PlanningRunWorker.guard: solo trips or PLAN_ABOVE_SOLO).
  const losing = report.runsList.filter((r) => r.savings < 0).map((r) => `${r.number}: ${r.savings}`);
  if (losing.length) test.info().annotations.push({ type: 'note', description: `runs with negative savings: ${losing.join(', ')}` });
  const fallbackCounted = report.runsList.some((r) => byId.get(r.id)?.matrixSource !== 'GRAPHHOPPER');
  test.info().annotations.push({
    type: 'note',
    description: `${month}: ${report.runsList.length} run(s), FALLBACK runs ${fallbackCounted ? 'counted (local stand)' : 'excluded (ADR-013)'}`,
  });

  // 2. The aggregates are computed from those runs.
  expect(report.runs).toBe(report.runsList.length);
  const solo = report.runsList.reduce((s, r) => s + byId.get(r.id)!.soloCost, 0);
  const plan = report.runsList.reduce((s, r) => s + r.cost, 0);
  const savings = report.savings!;
  near(savings, solo - plan, 0.05, 'savings = Σ solo − Σ plan');
  near(savings, report.runsList.reduce((s, r) => s + r.savings, 0), 0.05, 'savings = Σ run savings');
  near(report.savingsShare!, savings / solo, 0.0005, 'savingsShare = savings / Σ solo');
  expect(savings, 'consolidation beats solo trips').toBeGreaterThan(0);
  const point = report.costSeries.find((p) => p.month === month);
  expect(point, `cost series point of ${month}`).toBeTruthy();
  near(point!.solo, solo, 0.05, 'cost series solo');
  near(point!.plan, plan, 0.05, 'cost series plan');

  // 3. SCR-401 renders the numbers of the report it loaded. Parallel specs (E2E-01, E2E-07) approve runs of this month
  //    while this one runs, so the screen's report may already contain one more run than the snapshot above: the UI is
  //    compared with the report response the page itself received, which must still satisfy the aggregates.
  await ssoLogin(page, PLANNER);
  const pageReport = page.waitForResponse(
    (r) => r.request().method() === 'GET' && r.url().includes(`/api/v1/logistics/reports?month=${month}`) && r.ok(),
    AFTER_RELOAD
  );
  await page.goto('/logistics/reports');
  if (month !== months[0]) {
    await page.getByRole('button', { name: monthTitle(months[0]!) }).click(AFTER_RELOAD);
    await page.getByRole('menuitemradio', { name: monthTitle(month) }).click();
  }
  const shown = (await (await pageReport).json()) as LogisticsReport;
  expect(shown.savings, 'report of the screen has a saving').not.toBeNull();
  expect(shown.runs).toBe(shown.runsList.length);
  near(shown.savings!, shown.runsList.reduce((s, r) => s + r.savings, 0), 0.05, 'screen report: savings = Σ run savings');
  for (const row of report.runsList) {
    expect(shown.runsList.some((r) => r.id === row.id), `run ${row.number} of the snapshot is still on the screen report`).toBe(true);
  }
  await expect(page.getByRole('heading', { name: 'Raporty logistyki' })).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText('Oszczędność vs kursy solo', { exact: true })).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(moneyPattern(shown.savings!)).first(), 'KPI savings').toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(new RegExp(`${shown.runs} przebieg`)).first()).toBeVisible();
  for (const row of shown.runsList.slice(0, 5)) {
    await expect(page.getByRole('row').filter({ hasText: String(row.number) }).first(), `run ${row.number} row`).toBeVisible();
  }
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e05-logistics-savings.png', fullPage: true });

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
