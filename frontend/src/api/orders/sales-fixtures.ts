import { masterProductsFixtures } from '@/api/catalog/offers-fixtures';
import { fromGrosze, gross23, lineNet, sumMoney, toGrosze, unitPriceFor, vat23 } from '@/api/catalog/offers-pricing';
import { onFixtureEvents } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';
import type { PriceSource } from '@/components/money/PriceSourceTag';
import type { OrderStatus } from '@/types/scm-domain';

import { BUYER_COMPANY, purchaseOrdersFixtures, withHistoryUpTo } from './purchase-fixtures';
import type { PurchaseOrder, PurchaseOrderLine } from './purchase-types';
import type {
  BatchAllocation,
  CostAdjustment,
  OrderProfit,
  ProfitRow,
  SalesBuyer,
  SalesOrder,
  SalesOrderLine,
  SalesStage,
  SalesTab,
  SellerCancelReason,
  SellerDisputeResponse,
} from './sales-types';

// TODO(api): seller order projection (GET /api/v1/orders?role=seller with buyer, batches, profit) is not exposed by
// the gateway. Fixture mode reuses the buyer's purchase-order store (same orders on both sides) and adds orders
// of other buyers that only the seller sees (Delikatesy Centrum, Max-Bud).

/** The demo seller (ChemPol S.A.) — the company of the Sprzedaż workspace in fixture mode. */
export const CURRENT_SELLER_ID = 'seller-chempol';
const SELLER_NAME = 'ChemPol S.A.';
/** Category commission snapshot (note 35 §4: 2–5 % per category; packaging and chemicals at 4 %). */
export const COMMISSION_PCT = 4;

const HOUR = 3_600_000;
const at = (daysFromNow: number, hour: number, minute = 0) => {
  const d = new Date();
  d.setDate(d.getDate() + daysFromNow);
  d.setHours(hour, minute, 0, 0);
  return d.toISOString();
};

// ---------------------------------------------------------------------------------------------- buyers

const NOWAK: SalesBuyer = {
  name: BUYER_COMPANY,
  legalName: `${BUYER_COMPANY} sp. j.`,
  nip: '5261042837',
  address: 'ul. Szyszkowa 35, Warszawa',
};

const OTHER_BUYERS = {
  delikatesy: { name: 'Delikatesy Centrum', legalName: 'Delikatesy Centrum sp. z o.o.', nip: '9512267041', address: 'ul. Piotrkowska 120, Łódź' },
  maxbud: { name: 'Max-Bud sp. z o.o.', legalName: 'Max-Bud sp. z o.o.', nip: '7792430915', address: 'ul. Głogowska 210, Poznań' },
} satisfies Record<string, SalesBuyer>;

/** All buyers the seller has orders / price lists / contracts with (DLG-204, DLG-210 pickers). */
export const SELLER_BUYERS: SalesBuyer[] = [NOWAK, OTHER_BUYERS.delikatesy, OTHER_BUYERS.maxbud];

// ---------------------------------------------------------------------------------------------- costs

interface BatchCost {
  batch: string;
  unitCost: string;
  /** Units of this batch available to one order (FEFO: the rest comes from the next batch). */
  cap?: number;
}

/** Batch landed costs per master product (PZ unit cost; FEFO order). */
const BATCH_COSTS: Record<string, BatchCost[]> = {
  'folia-stretch-23': [{ batch: 'F-2611-07', unitCost: '12.90' }],
  'srodek-chempol-pro-5l': [
    { batch: 'C-2610-22', unitCost: '29.10', cap: 72 },
    { batch: 'C-2611-03', unitCost: '29.60' },
  ],
  'tasma-pakowa-48': [{ batch: 'T-2610-14', unitCost: '2.18' }],
  'rekawice-nitrylowe-m': [{ batch: 'R-2609-30', unitCost: '17.90' }],
  'odtluszczacz-chempol-pro-10l': [{ batch: 'O-2611-02', unitCost: '52.40' }],
};

/** PZK/SZC1/2026/11/0003: transport surcharge to PZ/SZC1/2026/11/0042 raised the cost of batch F-2611-07. */
const PZK = { document: 'PZK/SZC1/2026/11/0003', receipt: 'PZ/SZC1/2026/11/0042', batch: 'F-2611-07', unitDelta: '0.096' };

const addUnitCost = (a: string, b: string) => (Number(a) + Number(b)).toFixed(3).replace(/0$/, '');

function allocate(line: PurchaseOrderLine): BatchAllocation[] {
  const batches = BATCH_COSTS[line.masterProductId] ?? [
    { batch: 'B-2611-01', unitCost: fromGrosze(Math.round(toGrosze(line.unitPrice) * 0.8)) },
  ];
  const result: BatchAllocation[] = [];
  let rest = line.quantity;
  batches.forEach((b, i) => {
    if (rest <= 0) return;
    const qty = i === batches.length - 1 || !b.cap ? rest : Math.min(rest, b.cap);
    const unitCost = b.batch === PZK.batch ? addUnitCost(b.unitCost, PZK.unitDelta) : b.unitCost;
    result.push({ batch: b.batch, quantity: qty, unitCost });
    rest -= qty;
  });
  return result;
}

/** Cost of a quantity at a (possibly 3-decimal) unit cost, in grosze. */
const costGrosze = (unitCost: string, quantity: number) => Math.round(Number(unitCost) * quantity * 100);

// ---------------------------------------------------------------------------------------------- seller-only orders

function buildLine(masterProductId: string, quantity: number, priceSource?: PriceSource): PurchaseOrderLine {
  const product = masterProductsFixtures.find((p) => p.id === masterProductId)!;
  const offer = product.offers.find((o) => o.seller.id === CURRENT_SELLER_ID)!;
  const unitPrice = unitPriceFor(offer, quantity);
  return {
    offerId: offer.id,
    masterProductId,
    productName: product.name,
    gtin: product.gtin,
    quantity,
    unit: offer.unit,
    unitPrice,
    priceSource: priceSource ?? (offer.tiers.length > 1 && quantity >= offer.tiers[1]!.minQty ? 'prog' : offer.priceSource),
    lineNet: lineNet(unitPrice, quantity),
  };
}

let invoiceSeq = 90;
function sellerOnlyOrder(
  number: string,
  status: OrderStatus,
  buyer: SalesBuyer,
  lines: PurchaseOrderLine[],
  placedDaysAgo: number,
  extra: Partial<PurchaseOrder> = {},
): PurchaseOrder {
  const goodsNet = sumMoney(lines.map((l) => l.lineNet));
  const deliveryNet = '80.00';
  const net = sumMoney([goodsNet, deliveryNet]);
  const totalGross = gross23(net);
  const paid = !['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'CANCELLED', 'CANCELLED_OUT_OF_STOCK'].includes(status);
  const placedAt = at(-placedDaysAgo, 9, 40);
  const invoice = `FV/2026/11/${String(invoiceSeq++).padStart(5, '0')}`;
  const goodsGross = gross23(goodsNet);
  const order: PurchaseOrder = {
    id: number,
    number,
    checkoutGroupId: `grp-${number}`,
    status,
    riskReview: false,
    seller: { id: CURRENT_SELLER_ID, name: SELLER_NAME, city: 'Szczecin', nip: '8512345678', score: 92 },
    placedAt,
    placedBy: buyer.name,
    location: { id: `loc-${buyer.nip}`, name: buyer.name, address: buyer.address.split(',')[0]!, city: buyer.address.split(', ')[1] ?? '', hasGeo: true },
    window: { start: at(-placedDaysAgo + 4, 8), end: at(-placedDaysAgo + 4, 12) },
    lines,
    goodsNet,
    deliveryNet,
    vat: vat23(net),
    totalGross,
    paidGross: paid ? totalGross : '0.00',
    paymentDueAt: new Date(Date.parse(placedAt) + 48 * HOUR).toISOString(),
    invoices: [{ id: invoice, number: invoice, kind: 'GOODS', gross: goodsGross, paid: paid ? goodsGross : '0.00', status: paid ? 'PAID' : 'ISSUED' }],
    history: [],
    ...extra,
  };
  const onPath = ['SUBMITTED', 'PAID', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED', 'COMPLETED'].includes(status);
  // Off-path statuses (CANCELLED) keep the history up to SUBMITTED but their own status.
  return { ...withHistoryUpTo(order, onPath ? status : 'SUBMITTED'), status };
}

function seedSellerOnly(): PurchaseOrder[] {
  invoiceSeq = 90;
  const { delikatesy, maxbud } = OTHER_BUYERS;
  const list = [
    sellerOnlyOrder('ZAM/2026/11/0137', 'IN_PROCESSING', delikatesy, [buildLine('tasma-pakowa-48', 324), buildLine('rekawice-nitrylowe-m', 50), buildLine('odtluszczacz-chempol-pro-10l', 24)], 1),
    sellerOnlyOrder('ZAM/2026/11/0140', 'IN_PROCESSING', maxbud, [buildLine('folia-stretch-23', 200), buildLine('tasma-pakowa-48', 108), buildLine('srodek-chempol-pro-5l', 40), buildLine('rekawice-nitrylowe-m', 60), buildLine('odtluszczacz-chempol-pro-10l', 30)], 1),
    sellerOnlyOrder('ZAM/2026/11/0141', 'SUBMITTED', maxbud, [buildLine('odtluszczacz-chempol-pro-10l', 600), buildLine('folia-stretch-23', 480)], 0, { riskReview: true }),
    sellerOnlyOrder('ZAM/2026/11/0133', 'SHIPPED', delikatesy, [buildLine('srodek-chempol-pro-5l', 60), buildLine('tasma-pakowa-48', 216)], 4),
    sellerOnlyOrder('ZAM/2026/11/0131', 'DELIVERED', maxbud, [buildLine('folia-stretch-23', 100), buildLine('srodek-chempol-pro-5l', 36)], 7),
    sellerOnlyOrder('ZAM/2026/11/0129', 'COMPLETED', delikatesy, [buildLine('rekawice-nitrylowe-m', 120), buildLine('srodek-chempol-pro-5l', 24)], 10),
    sellerOnlyOrder('ZAM/2026/11/0122', 'COMPLETED', maxbud, [buildLine('odtluszczacz-chempol-pro-10l', 48)], 15),
    sellerOnlyOrder('ZAM/2026/11/0118', 'CANCELLED', delikatesy, [buildLine('tasma-pakowa-48', 108)], 18),
  ];
  // ZAM/2026/11/0131: the buyer reported two damaged canisters (SPR/2026/11/0007).
  const disputed = list.find((o) => o.number === 'ZAM/2026/11/0131')!;
  disputed.status = 'DISPUTED';
  disputed.dispute = { number: 'SPR/2026/11/0007', status: 'OPEN', reason: 'damage' };
  disputed.history = [...disputed.history, { status: 'DISPUTED', at: at(-1, 15, 10), note: maxbud.name }];
  // Verified buyers on bank-transfer terms: 0137 not paid yet, 0140 paid in part (SCR-226 "Oczekuje" / "Częściowo").
  const onTerms = (number: string, paid: string) => {
    const o = list.find((x) => x.number === number)!;
    o.invoices = o.invoices.map((inv) => ({ ...inv, paid, status: paid === '0.00' ? 'ISSUED' : 'PARTIALLY_PAID' }));
    o.paidGross = paid;
  };
  onTerms('ZAM/2026/11/0137', '0.00');
  onTerms('ZAM/2026/11/0140', '1000.00');
  const cancelled = list.find((o) => o.number === 'ZAM/2026/11/0118')!;
  cancelled.history = [...cancelled.history, { status: 'CANCELLED', at: at(-17, 10), note: delikatesy.name }];
  return list;
}

/** Orders of buyers other than the demo buyer — visible in the Sprzedaż workspace only. */
export const sellerOnlyOrdersFixtures = createFixtureCollection<PurchaseOrder>(seedSellerOnly);

// ---------------------------------------------------------------------------------------------- seller-side state

interface SalesState {
  orderId: string;
  readyForPickup?: boolean;
  sellerResponse?: SellerDisputeResponse;
  sellerCancel?: { reason: SellerCancelReason; message: string; at: string };
}

/** Warehouse readiness and seller answers that are not part of the buyer's order model. */
export const salesStateFixtures = createFixtureCollection<SalesState>(() => [{ orderId: 'ZAM/2026/11/0140', readyForPickup: true }]);

export function patchSalesState(orderId: string, patch: Omit<SalesState, 'orderId'>): void {
  const current = salesStateFixtures.find((s) => s.orderId === orderId) ?? { orderId };
  salesStateFixtures.upsert({ ...current, ...patch }, (s) => s.orderId);
}

// DLG-314 in the seller's warehouse: the order is ready for the carrier's pickup (SCR-213 "Gotowe do odbioru").
onFixtureEvents({
  'shipment.ready': (e) => patchSalesState(e.orderNumber, { readyForPickup: true }),
});

// ---------------------------------------------------------------------------------------------- projection

const NEW: OrderStatus[] = ['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'DRAFT'];

function stageOf(order: PurchaseOrder, state: SalesState | undefined): SalesStage {
  const s = order.status;
  if (order.riskReview && s === 'SUBMITTED') return 'risk';
  if (NEW.includes(s)) return 'new';
  if (s === 'PAID' || s === 'IN_PROCESSING') return state?.readyForPickup ? 'ready' : 'toPick';
  if (s === 'SHIPPED') return 'shipped';
  if (s === 'DELIVERED') return 'delivered';
  if (s === 'COMPLETED') return 'completed';
  if (s === 'DISPUTED') return 'disputed';
  return 'cancelled';
}

export const STAGE_TAB: Record<SalesStage, Exclude<SalesTab, 'all'>> = {
  risk: 'new',
  new: 'new',
  toPick: 'active',
  ready: 'active',
  shipped: 'active',
  disputed: 'active',
  delivered: 'done',
  completed: 'done',
  cancelled: 'cancelled',
};

function buyerOf(order: PurchaseOrder): SalesBuyer {
  return SELLER_BUYERS.find((b) => b.name === order.placedBy) ?? NOWAK;
}

function readyByOf(order: PurchaseOrder): string {
  const d = new Date(order.window.start);
  d.setDate(d.getDate() - 1);
  d.setHours(14, 0, 0, 0);
  return d.toISOString();
}

const wzNumber = (order: PurchaseOrder) => `WZ/SZC1/2026/11/${String(170 + Number(order.number.slice(-4))).padStart(4, '0')}`;

export function toSalesOrder(order: PurchaseOrder): SalesOrder {
  const state = salesStateFixtures.find((s) => s.orderId === order.id);
  const stage = stageOf(order, state);
  const lines: SalesOrderLine[] = order.lines.map((l) => ({ ...l, allocations: allocate(l) }));
  const folia = lines.find((l) => l.allocations.some((a) => a.batch === PZK.batch));
  const costAdjustment: CostAdjustment | null = folia
    ? {
        ...PZK,
        orderDelta: fromGrosze(
          folia.allocations.filter((a) => a.batch === PZK.batch).reduce((s, a) => s + costGrosze(PZK.unitDelta, a.quantity), 0),
        ),
      }
    : null;
  const claimLine =
    lines.find((l) => l.offerId === order.dispute?.offerId) ??
    lines.find((l) => l.masterProductId === 'srodek-chempol-pro-5l') ??
    lines[lines.length - 1]!;
  const claimQty = order.dispute?.quantity ?? 2;
  const picked = ['toPick', 'ready'].includes(stage);
  const issued = ['shipped', 'delivered', 'completed', 'disputed'].includes(stage);
  return {
    ...order,
    lines,
    buyer: buyerOf(order),
    stage,
    readyBy: stage === 'risk' || stage === 'cancelled' ? null : readyByOf(order),
    pickupTrip: stage === 'risk' || stage === 'cancelled' || stage === 'new' ? null : order.shipment?.trip ?? 'TR-0412',
    goodsIssue: picked || issued ? { number: wzNumber(order), status: issued ? 'APPROVED' : 'DRAFT' } : null,
    commissionPct: COMMISSION_PCT,
    costAdjustment,
    disputeClaim: order.dispute
      ? {
          lineName: claimLine.productName,
          quantity: claimQty,
          unit: claimLine.unit,
          value: order.dispute.claimGross ?? gross23(lineNet(claimLine.unitPrice, claimQty)),
          description: order.dispute.description ?? 'Dwa kanistry z pękniętym korpusem, wyciek przy rozładunku. Kierowca odnotował brak w PoD.',
          pod: 'brak odnotowany przez kierowcę',
        }
      : null,
    sellerResponse: state?.sellerResponse ?? null,
    sellerCancel: state?.sellerCancel ?? null,
  };
}

/** All orders of the current seller: the shared purchase-order store + seller-only orders. */
export function allSalesOrders(): SalesOrder[] {
  return [...purchaseOrdersFixtures.all().filter((o) => o.seller.id === CURRENT_SELLER_ID), ...sellerOnlyOrdersFixtures.all()]
    .map(toSalesOrder)
    .sort((a, b) => b.placedAt.localeCompare(a.placedAt) || b.number.localeCompare(a.number));
}

/** Updates an order in whichever store holds it (purchase orders stay visible to the buyer). */
export function updateSalesOrder(orderId: string, patch: (o: PurchaseOrder) => PurchaseOrder): PurchaseOrder | undefined {
  if (purchaseOrdersFixtures.find((o) => o.id === orderId)) return purchaseOrdersFixtures.update((o) => o.id === orderId, patch);
  return sellerOnlyOrdersFixtures.update((o) => o.id === orderId, patch);
}

// ---------------------------------------------------------------------------------------------- profit

/** Order profit = goods net − batch cost (FEFO, after PZK) − commission (note 35 §5). */
export function profitOf(order: SalesOrder): OrderProfit {
  const rows: ProfitRow[] = [];
  let before = 0;
  for (const line of order.lines) {
    const lineRevenue = toGrosze(line.lineNet);
    let assigned = 0;
    line.allocations.forEach((a, i) => {
      const last = i === line.allocations.length - 1;
      const revenue = last ? lineRevenue - assigned : Math.round((lineRevenue * a.quantity) / line.quantity);
      assigned += revenue;
      const cogs = costGrosze(a.unitCost, a.quantity);
      const commission = Math.round((revenue * order.commissionPct) / 100);
      const adjusted = Boolean(order.costAdjustment && a.batch === order.costAdjustment.batch);
      if (adjusted) before += costGrosze(order.costAdjustment!.unitDelta, a.quantity);
      rows.push({
        key: `${line.offerId}-${a.batch}`,
        productName: line.productName,
        batch: a.batch,
        quantity: a.quantity,
        unit: line.unit,
        revenue: fromGrosze(revenue),
        unitCost: a.unitCost,
        cogs: fromGrosze(cogs),
        commission: fromGrosze(commission),
        profit: fromGrosze(revenue - cogs - commission),
        adjusted,
      });
    });
  }
  const sum = (key: keyof Pick<ProfitRow, 'revenue' | 'cogs' | 'commission' | 'profit'>) => rows.reduce((s, r) => s + toGrosze(r[key]), 0);
  const revenue = sum('revenue');
  const profit = sum('profit');
  const pct = (g: number) => (revenue ? Math.round((g / revenue) * 1000) / 10 : 0);
  return {
    revenue: fromGrosze(revenue),
    cogs: fromGrosze(sum('cogs')),
    commission: fromGrosze(sum('commission')),
    profit: fromGrosze(profit),
    marginPct: pct(profit),
    marginBeforeAdjustmentPct: order.costAdjustment ? pct(profit + before) : null,
    rows,
    quantity: rows.reduce((s, r) => s + r.quantity, 0),
  };
}
