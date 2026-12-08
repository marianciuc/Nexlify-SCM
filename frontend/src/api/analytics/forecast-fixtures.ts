import { createFixtureCollection } from '@/api/fixture-store';
import { reject } from '@/api/trade/counterparties';

import type {
  AgeBucketView,
  AuditView,
  CostsView,
  ForecastPointView,
  HistoryWeek,
  ProductPrices,
  ProductSales,
  PurchasePriceList,
  ReplenishmentDetail,
  ReplenishmentItem,
  ReplenishmentList,
  ReplenishmentStatus,
  RunView,
  SettingsView,
  StockHealthItem,
  StockHealthView,
  SupplierRef,
} from './forecast-types';

// Fixture mode only (dev, `VITE_FIXTURES=true`): the analytics API in memory, with the shapes of `ForecastDtos` and the
// numbers of spec §14: the §14.4 product (ORDER_NOW, order 108), the §14.6 receipts, the §14.7 verdict.

export const FIXTURE_SUPPLIER: SupplierRef = { id: 'sup-pak-serwis', name: 'Pak-Serwis Sp. z o.o.' };
const SECOND_SUPPLIER: SupplierRef = { id: 'sup-agro-hurt', name: 'Agro-Hurt S.A.' };

export const ROP_PRODUCT_ID = 'prd-fs-20-500';
export const WAREHOUSE_ID = 'wh-main';

const DAY = 86_400_000;

function mondayOf(date: Date): Date {
  const copy = new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate()));
  copy.setUTCDate(copy.getUTCDate() - ((copy.getUTCDay() + 6) % 7));
  return copy;
}
const isoDay = (date: Date) => date.toISOString().slice(0, 10);
/** Monday of the last complete week. */
const lastCompleteWeek = () => new Date(mondayOf(new Date()).getTime() - 7 * DAY);

// ------------------------------------------------------------------------------------------------ settings and runs

export const DEFAULT_SETTINGS: SettingsView = {
  serviceLevel: '0.950',
  reviewWeeks: 2,
  overstockWeeks: 12,
  deadStockDays: 90,
  defaultLeadTimeDays: 14,
  version: 0,
  updatedAt: null,
  updatedByEmail: null,
};

export const settingsFixtures = createFixtureCollection<SettingsView>(() => [{ ...DEFAULT_SETTINGS }]);

const finished = () => new Date(Date.now() - 6 * 3_600_000).toISOString();

export const runFixtures = createFixtureCollection<RunView>(() => [
  {
    id: 'run-1',
    trigger: 'NIGHTLY',
    status: 'OK',
    startedAt: finished(),
    finishedAt: finished(),
    asOfWeek: isoDay(lastCompleteWeek()),
    products: 6,
    requestedByEmail: null,
    error: null,
  },
]);

export const latestRun = (): RunView => runFixtures.all().find((r) => r.status === 'OK')!;

// ------------------------------------------------------------------------------------------- replenishment items

const base: Omit<ReplenishmentItem, 'productId' | 'sku' | 'name' | 'status'> = {
  unit: 'szt.',
  demandClass: 'SMOOTH',
  method: 'SES',
  velocity4w: null,
  velocity13w: null,
  forecastWeekly: null,
  wape: null,
  wapeReason: null,
  wapeQuality: null,
  leadTimeDays: 10,
  leadTimeSource: 'OBSERVED_PRODUCT',
  safetyStock: null,
  reorderPoint: null,
  currentRopTotal: null,
  available: 0,
  onOrder: 0,
  suggestedQty: 0,
  coverWeeks: null,
  excessQty: null,
  excessValue: null,
  purchaseVerdict: null,
  purchased26w: null,
  sold26w: null,
  supplier: FIXTURE_SUPPLIER,
  warehouseId: WAREHOUSE_ID,
};

/** §14.4: d = 40, σe = 12, L = 10 days, 95 %, R = 2 → SS 30,17, ROP 88, S 168, position 60 → order 108. */
const orderNow: ReplenishmentItem = {
  ...base,
  productId: ROP_PRODUCT_ID,
  sku: 'FS-20-500',
  name: 'Filtr siatkowy 20 mm, 500 szt.',
  status: 'ORDER_NOW',
  velocity4w: 41.5,
  velocity13w: 39.2,
  forecastWeekly: 40,
  wape: 0.1834,
  wapeQuality: 'GOOD',
  safetyStock: 30.17,
  reorderPoint: 88,
  currentRopTotal: 50,
  available: 60,
  suggestedQty: 108,
  coverWeeks: 1.5,
};

const orderSoon: ReplenishmentItem = {
  ...base,
  productId: 'prd-tp-48-66',
  sku: 'TP-48-66',
  name: 'Taśma pakowa 48 mm × 66 m',
  status: 'ORDER_SOON',
  method: 'SES_SEASONAL',
  velocity4w: 61,
  velocity13w: 58.5,
  forecastWeekly: 60,
  wape: 0.3412,
  wapeQuality: 'MODERATE',
  leadTimeDays: 7,
  leadTimeSource: 'OBSERVED_SUPPLIER',
  safetyStock: 24.8,
  reorderPoint: 85,
  currentRopTotal: 80,
  available: 100,
  suggestedQty: 0,
  coverWeeks: 1.7,
  supplier: SECOND_SUPPLIER,
};

const ok: ReplenishmentItem = {
  ...base,
  productId: 'prd-rn-m-100',
  sku: 'RN-M-100',
  name: 'Rękawice nitrylowe M, 100 szt.',
  status: 'OK',
  velocity4w: 20,
  velocity13w: 19,
  forecastWeekly: 20,
  wape: 0.2103,
  wapeQuality: 'MODERATE',
  leadTimeDays: 14,
  leadTimeSource: 'DEFAULT',
  safetyStock: 18,
  reorderPoint: 58,
  currentRopTotal: 60,
  available: 150,
  coverWeeks: 7.5,
};

/** Own consistent numbers: d = 29, L + R + 12 = 15,43 weeks → threshold 448, available 900 → excess 452 at 12,50. §14.7 verdict. */
const overstock: ReplenishmentItem = {
  ...base,
  productId: 'prd-cp-pro-5',
  sku: 'CP-PRO-5',
  name: 'Karton prosty 5 warstw',
  status: 'OVERSTOCK',
  velocity4w: 28,
  velocity13w: 29.5,
  forecastWeekly: 29,
  wape: 0.1521,
  wapeQuality: 'GOOD',
  safetyStock: 14.2,
  reorderPoint: 55,
  currentRopTotal: 40,
  available: 900,
  coverWeeks: 31,
  excessQty: 452,
  excessValue: '5650.00',
  purchaseVerdict: 'TOO_MUCH',
  purchased26w: 900,
  sold26w: 600,
};

const dead: ReplenishmentItem = {
  ...base,
  productId: 'prd-cp-fl-5',
  sku: 'CP-FL-5',
  name: 'Karton klapowy 5 warstw',
  status: 'DEAD',
  demandClass: null,
  method: null,
  forecastWeekly: 0,
  leadTimeSource: 'DEFAULT',
  leadTimeDays: 14,
  available: 120,
  excessQty: 120,
  excessValue: '1500.00',
  coverWeeks: null,
  purchased26w: 0,
  sold26w: 0,
};

/** No 8 weeks of history yet: every forecast number is undefined, with the reason. */
const noHistory: ReplenishmentItem = {
  ...base,
  productId: 'prd-no-50-1000',
  sku: 'NO-50-1000',
  name: 'Nóż do kartonów 50 mm',
  status: 'NO_HISTORY',
  demandClass: null,
  method: null,
  wapeReason: 'NO_HISTORY',
  leadTimeSource: 'DEFAULT',
  leadTimeDays: 14,
  available: 30,
  supplier: null,
  warehouseId: null,
};

const ITEMS: ReplenishmentItem[] = [orderNow, orderSoon, ok, overstock, dead, noHistory];
const STATUSES: ReplenishmentStatus[] = ['ORDER_NOW', 'ORDER_SOON', 'OVERSTOCK', 'DEAD', 'OK', 'NO_HISTORY', 'EXCLUDED'];

export const productSettingsFixtures = createFixtureCollection<{ productId: string; leadTimeDays: number | null; excluded: boolean; note: string | null; version: number }>(() => []);

export function replenishmentListFixture(params: { status?: string; q?: string; supplierId?: string; sort?: string } = {}): ReplenishmentList {
  const settings = settingsFixtures.all()[0]!;
  const q = params.q?.trim().toLowerCase();
  const items = ITEMS.filter(
    (i) =>
      (!params.status || i.status === params.status) &&
      (!params.supplierId || i.supplier?.id === params.supplierId) &&
      (!q || i.sku.toLowerCase().includes(q) || i.name.toLowerCase().includes(q)),
  );
  const counts = Object.fromEntries(STATUSES.map((s) => [s, ITEMS.filter((i) => i.status === s).length]));
  return { run: latestRun(), settings, counts, items };
}

function history(weeks: number, level: number): HistoryWeek[] {
  const last = lastCompleteWeek().getTime();
  return Array.from({ length: weeks }, (_, i) => {
    const wave = Math.round(level * (0.85 + 0.3 * ((i * 7) % 10) / 10));
    return { week: isoDay(new Date(last - (weeks - 1 - i) * 7 * DAY)), direct: Math.round(wave * 0.7), market: wave - Math.round(wave * 0.7) };
  });
}

const MONTH_INDICES = [0.82, 0.85, 0.95, 1.02, 1.1, 1.18, 1.2, 1.12, 1.05, 0.98, 0.9, 0.83];

/** Two years of monthly indices for the seasonal winner; the others have too short a history (below 104 weeks). */
function seasonalityOf(item: ReplenishmentItem): ReplenishmentDetail['seasonality'] {
  if (item.method !== 'SES_SEASONAL') return { indices: [], strength: 'NONE', reason: 'SHORT_HISTORY', years: [] };
  return {
    indices: MONTH_INDICES,
    strength: 'STRONG',
    reason: null,
    years: [
      { year: 2025, months: MONTH_INDICES.map((v) => Math.round(v * 60)) },
      { year: 2026, months: MONTH_INDICES.map((v, i) => (i < 11 ? Math.round(v * 62) : null)) },
    ],
  };
}

export function replenishmentDetailFixture(productId: string): ReplenishmentDetail {
  const item = ITEMS.find((i) => i.productId === productId);
  if (!item) throw reject(404, 'NOT_FOUND', 'Product not found');
  const run = latestRun();
  const weekly = item.forecastWeekly ?? 0;
  const next = lastCompleteWeek().getTime();
  const forecast: ForecastPointView[] = Array.from({ length: 12 }, (_, i) => ({
    week: isoDay(new Date(next + (i + 1) * 7 * DAY)),
    value: weekly,
    lo80: Math.max(0, Math.round(weekly * 0.7 * 100) / 100),
    hi80: Math.round(weekly * 1.3 * 100) / 100,
  }));
  const past = history(26, weekly || 1);
  const hasPlan = item.reorderPoint !== null && item.method !== null;
  return {
    item,
    runId: run.id,
    history: item.method ? past : [],
    forecast: item.method ? forecast : [],
    backtest: item.method ? past.slice(-13).map((w) => ({ week: w.week, actual: w.direct + w.market, forecast: weekly })) : [],
    candidates: item.method
      ? [
          { method: 'MA4', alpha: null, wape: 0.2412, bias: 0.01, mase: 0.91, sigmaE: 13.1, reason: null, maseReason: null },
          { method: 'SES', alpha: 0.2, wape: item.wape, bias: -0.012, mase: 0.82, sigmaE: 12, reason: null, maseReason: null },
          { method: 'SBA', alpha: 0.1, wape: null, bias: null, mase: null, sigmaE: null, reason: 'NOT_CANDIDATE', maseReason: 'NOT_CANDIDATE' },
        ]
      : [],
    baselineWape: item.method ? 0.2412 : null,
    seasonality: seasonalityOf(item),
    leadTime: {
      days: item.leadTimeDays,
      sdDays: item.status === 'ORDER_NOW' ? 2 : null,
      source: item.leadTimeSource ?? 'DEFAULT',
      observations:
        item.status === 'ORDER_NOW'
          ? [
              { purchaseOrderNumber: 'ZZ/2026/11/0004', supplierName: FIXTURE_SUPPLIER.name, sentOn: '2026-11-03', firstReceiptOn: '2026-11-10', documentNumber: 'PZ/2026/11/0021', days: 7 },
              { purchaseOrderNumber: 'ZZ/2026/11/0007', supplierName: FIXTURE_SUPPLIER.name, sentOn: null, firstReceiptOn: '2026-11-21', documentNumber: 'PZ/2026/11/0033', days: 9 },
              { purchaseOrderNumber: 'ZZ/2026/10/0012', supplierName: FIXTURE_SUPPLIER.name, sentOn: '2026-10-05', firstReceiptOn: '2026-10-10', documentNumber: 'PZ/2026/10/0018', days: 5 },
            ]
          : [],
    },
    calculation: hasPlan
      ? {
          z: 1.6449,
          serviceLevel: '0.950',
          leadTimeWeeks: 1.4286,
          sigmaE: item.status === 'ORDER_NOW' ? 12 : null,
          sigmaESource: item.status === 'ORDER_NOW' ? 'BACKTEST_RMSE' : 'ESTIMATED',
          d: weekly,
          sigmaLWeeks: 0.2857,
          dlt: Math.round(weekly * 1.4286 * 100) / 100,
          safetyStock: item.safetyStock ?? 0,
          reorderPoint: item.reorderPoint ?? 0,
          reviewWeeks: 2,
          orderUpTo: Math.ceil((item.reorderPoint ?? 0) + weekly * 2),
          position: (item.available ?? 0) + (item.onOrder ?? 0),
        }
      : null,
    levels: [{ warehouseId: WAREHOUSE_ID, code: 'MAG-1', reorderPoint: item.currentRopTotal, maxLevel: 200, reorderQty: 100 }],
    runs: runFixtures
      .all()
      .filter((r) => r.status === 'OK')
      .map((r) => ({ runId: r.id, finishedAt: r.finishedAt ?? r.startedAt, trigger: r.trigger, requestedByEmail: r.requestedByEmail, method: item.method, forecastWeekly: item.forecastWeekly, reorderPoint: item.reorderPoint, wape: item.wape })),
    productSettings: null,
  };
}

export const auditFixtures = createFixtureCollection<AuditView>(() => [
  {
    id: 'aud-1',
    at: new Date(Date.now() - DAY).toISOString(),
    actorEmail: 'owner@nowak.example',
    action: 'SETTINGS_UPDATED',
    productId: null,
    details: { before: { serviceLevel: '0.900', reviewWeeks: 2 }, after: { serviceLevel: '0.950', reviewWeeks: 2 } },
  },
]);

// ---------------------------------------------------------------------------------------------- every plan

function bucket(code: AgeBucketView['bucket'], qty: number, valueNet: string): AgeBucketView {
  return { bucket: code, qty, valueNet };
}

const ageingOf = (...qty: number[]): AgeBucketView[] => {
  const codes: AgeBucketView['bucket'][] = ['D0_30', 'D31_90', 'D91_180', 'D181_365', 'D365_PLUS'];
  return codes.map((code, i) => bucket(code, qty[i] ?? 0, ((qty[i] ?? 0) * 12.5).toFixed(2)));
};

const health = (productId: string, sku: string, name: string, status: StockHealthItem['status'], available: number, ageing: number[], velocity: number, lastSaleDaysAgo: number | null): StockHealthItem => ({
  productId,
  sku,
  name,
  available,
  valueNet: (available * 12.5).toFixed(2),
  ageing: ageingOf(...ageing),
  velocity4w: velocity,
  velocity13w: velocity,
  velocity52w: velocity,
  trend: velocity ? 0 : null,
  lastSaleAt: lastSaleDaysAgo === null ? null : new Date(Date.now() - lastSaleDaysAgo * DAY).toISOString(),
  daysWithoutSale: lastSaleDaysAgo,
  coverWeeks: velocity ? Math.round((available / velocity) * 10) / 10 : null,
  status,
});

export function stockHealthFixture(deadDays = 90): StockHealthView {
  const items = [
    health('prd-cp-fl-5', 'CP-FL-5', 'Karton klapowy 5 warstw', 'DEAD', 120, [0, 0, 0, 40, 80], 0, 200),
    health('prd-cp-pro-5', 'CP-PRO-5', 'Karton prosty 5 warstw', 'SLOW', 900, [100, 200, 300, 300, 0], 29, 3),
    health('prd-no-50-1000', 'NO-50-1000', 'Nóż do kartonów 50 mm', 'NEW', 30, [30], 0, null),
    health(ROP_PRODUCT_ID, 'FS-20-500', 'Filtr siatkowy 20 mm, 500 szt.', 'ACTIVE', 60, [40, 20], 40, 1),
  ];
  const sum = (pick: (i: StockHealthItem) => number) => items.reduce((s, i) => s + pick(i), 0);
  return {
    asOf: isoDay(new Date()),
    deadStockDays: deadDays,
    ageing: ageingOf(...[0, 1, 2, 3, 4].map((k) => sum((i) => i.ageing[k]!.qty))),
    totals: {
      available: sum((i) => i.available),
      valueNet: sum((i) => i.available * 12.5).toFixed(2),
      deadCount: 1,
      deadValueNet: (120 * 12.5).toFixed(2),
    },
    items,
  };
}

export function productSalesFixture(productId: string, weeks: number): ProductSales {
  const known = ITEMS.find((i) => i.productId === productId);
  if (!known) throw reject(404, 'NOT_FOUND', 'Product not found');
  const level = known.forecastWeekly ?? 0;
  return {
    productId,
    weeks: level ? history(weeks, level) : [],
    velocity4w: known.velocity4w ?? 0,
    velocity13w: known.velocity13w ?? 0,
    velocity52w: level,
    trend: known.velocity13w ? Math.round(((known.velocity4w ?? 0) / known.velocity13w - 1) * 10_000) / 10_000 : null,
    lastSaleAt: level ? new Date(Date.now() - 2 * DAY).toISOString() : null,
    revenueNet: (level * weeks * 18).toFixed(2),
  };
}

/** §14.6: PZ 40 pcs for 498,00 → 12,4500 and PZ 60 pcs for 780,00 → 13,0000; weighted average 12,7800; change +4,42 %. */
const RECEIPTS = [
  { postedAt: '2026-11-10T09:00:00Z', documentNumber: 'PZ/2026/11/0021', purchaseOrderNumber: 'ZZ/2026/11/0004', supplierName: FIXTURE_SUPPLIER.name, quantity: 40, unitPrice: '12.4500', amountNet: '498.00', leadTimeDays: 7 },
  { postedAt: '2026-11-21T09:00:00Z', documentNumber: 'PZ/2026/11/0033', purchaseOrderNumber: 'ZZ/2026/11/0007', supplierName: FIXTURE_SUPPLIER.name, quantity: 60, unitPrice: '13.0000', amountNet: '780.00', leadTimeDays: 9 },
];

export function productPricesFixture(productId: string): ProductPrices {
  if (productId !== ROP_PRODUCT_ID) return { receipts: [], suppliers: [], cheapestSupplierId: null };
  return {
    receipts: RECEIPTS.map((r) => ({ ...r })),
    suppliers: [{ supplierId: FIXTURE_SUPPLIER.id, name: FIXTURE_SUPPLIER.name, avgPrice: '12.7800', lastPrice: '13.0000', receipts: 2, avgLeadTimeDays: 8 }],
    cheapestSupplierId: FIXTURE_SUPPLIER.id,
  };
}

export function purchasePricesFixture(params: { from?: string; to?: string; supplierId?: string } = {}): PurchasePriceList {
  const row = {
    productId: ROP_PRODUCT_ID,
    sku: 'FS-20-500',
    name: 'Filtr siatkowy 20 mm, 500 szt.',
    lastPrice: '13.0000',
    lastSupplier: FIXTURE_SUPPLIER,
    avgPrice: '12.7800',
    prevAvgPrice: '12.4500',
    changePct: 0.0442,
    minPrice: '12.4500',
    maxPrice: '13.0000',
    receipts: 2,
  };
  return {
    from: params.from ?? '2026-06-08',
    to: params.to ?? isoDay(new Date()),
    items: [row],
    spendByMonth: [{ month: '2026-11', supplierId: FIXTURE_SUPPLIER.id, supplierName: FIXTURE_SUPPLIER.name, amountNet: '1278.00' }],
    topIncreases: [row],
  };
}

export function costsFixture(params: { from?: string; to?: string } = {}): CostsView {
  return {
    from: params.from ?? '2026-06-08',
    to: params.to ?? isoDay(new Date()),
    items: [
      { productId: ROP_PRODUCT_ID, sku: 'FS-20-500', name: 'Filtr siatkowy 20 mm, 500 szt.', channel: 'ALL', soldQty: 400, revenueNet: '9200.00', costedRevenueNet: '9200.00', costNet: '5112.00', marginNet: '4088.00', marginPct: 0.4443, linesWithoutCost: 0 },
      { productId: 'prd-cp-pro-5', sku: 'CP-PRO-5', name: 'Karton prosty 5 warstw', channel: 'ALL', soldQty: 300, revenueNet: '6000.00', costedRevenueNet: '4000.00', costNet: '3000.00', marginNet: '1000.00', marginPct: 0.25, linesWithoutCost: 3 },
    ],
  };
}
