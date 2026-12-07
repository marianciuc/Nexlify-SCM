import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import { counterpartyFixtures } from '@/api/trade/fixtures';

import {
  batchFixtures,
  receiveBatchFixture,
  WAREHOUSE_NAMES,
  type Batch,
  type BatchMovement,
  type StockDocumentType,
} from './batches';
import { stockFixtures } from './fixtures';
import { productFixtures, type ProductUnitView, type ProductView } from './products';

// ================================================================ SCR-306 … SCR-310 Dokumenty magazynowe
// TODO(api): no stock-document endpoints in the backend yet (vault 30-Services/34); fixture mode serves
// the Figma demo data and applies the stock effects of posting (PF-05).

export type StockDocStatus = 'DRAFT' | 'POSTED' | 'CANCELLED';
/**
 * Types that have an entry form (SCR-307 PZ, SCR-308 RW / PW / MM, SCR-309 PZK). WZ drafts are created from a sales
 * order (WS-2) and continue in the same form; there is no "new WZ" button, the batches are picked there.
 */
export type StockDocFormType = 'PZ' | 'WZ' | 'RW' | 'PW' | 'MM' | 'PZK';
export const STOCK_DOC_FORM_TYPES: StockDocFormType[] = ['PZ', 'WZ', 'RW', 'PW', 'MM', 'PZK'];
export type CostAllocationKey = 'weight' | 'value';
export type AdditionalCostKind = 'TRANSPORT' | 'CUSTOMS' | 'INSURANCE' | 'OTHER';
export const ADDITIONAL_COST_KINDS: AdditionalCostKind[] = ['TRANSPORT', 'CUSTOMS', 'INSURANCE', 'OTHER'];
export type IssueReason = 'DAMAGE' | 'EXPIRED' | 'INTERNAL_USE' | 'SAMPLES';
export const ISSUE_REASONS: IssueReason[] = ['DAMAGE', 'EXPIRED', 'INTERNAL_USE', 'SAMPLES'];
export type ReceiptReason = 'PRODUCTION_RETURN' | 'SURPLUS' | 'REPACK';
export const RECEIPT_REASONS: ReceiptReason[] = ['PRODUCTION_RETURN', 'SURPLUS', 'REPACK'];
export type TransferTransport = 'PLATFORM_TRIP' | 'OWN';
export const TRANSFER_TRANSPORTS: TransferTransport[] = ['PLATFORM_TRIP', 'OWN'];

/** Line as entered in a form (DLG-305). Receipts carry a purchase price, issues the batch cost. */
export interface StockDocLineInput {
  id: string;
  /** The company product (`productId` on the wire, returned by line views); absent only on a line no product was resolved for yet. */
  productId?: string;
  productName: string;
  /** Short name used in the cost allocation table (`Folia stretch 23 µm`). */
  shortName: string;
  gtin?: string;
  /** `szt.` / `op.`. */
  unit: string;
  batchNo: string;
  /** ISO date; `null` = no expiry. */
  expiresAt: string | null;
  /** Base-unit quantity (`unit` is the base unit's label). */
  quantity: number;
  /** Net purchase price (PZ / PW) or batch unit cost (RW / MM) per base unit — decimal string. */
  price: string;
  weightKgPerUnit: number;
  /** Typed in an additional unit (`3 karton`): the quantity as entered … */
  enteredQuantity?: number | null;
  /** … the unit code (`karton`), its label and the price per entered unit; all absent for a base-unit line. */
  enteredUnit?: string | null;
  enteredUnitLabel?: string | null;
  enteredPrice?: string | null;
  /**
   * The server did not send the price (the caller's role has no cost right): `price` is a placeholder, not data.
   * Saving such a line as it is would store 0.00 over the real price, so the forms ask for the price again first.
   */
  priceHidden?: boolean;
  /** `STOCKTAKE_MIXUP` on the INW lines of an accepted mix-up pair (read-only). */
  reason?: string;
  /** The `id` of the other line of a compensated pair (read-only). */
  linkedLineId?: string;
  /**
   * The line of the sales / purchase order this line fulfils (a document created from an order carries it on every
   * line). A line split into another batch keeps it, and saving sends it back: without it the server cannot match
   * the line to the order (an operator, who cannot type a price, would be refused "price required").
   */
  orderLineId?: string | null;
}

/** The line as the API wants it: an entered unit sends what was typed, the server converts to the base unit. */
export function toWireLine(input: StockDocLineInput): StockDocLineInput {
   
  const { priceHidden, ...line } = input;
  if (priceHidden) {
    // The caller has no cost right and never saw the price: send none, the server keeps the stored one (never 0).
    const blind: Partial<StockDocLineInput> & Record<string, unknown> = { ...line };
    for (const key of ['price', 'enteredPrice', 'allocated', 'unitCost', 'value']) delete blind[key];
    if (line.enteredUnit && line.enteredQuantity != null) {
      blind.unit = line.enteredUnit;
      blind.quantity = line.enteredQuantity;
    }
    return blind as StockDocLineInput;
  }
  if (!line.enteredUnit || line.enteredQuantity == null) return line;
  return {
    ...line,
    unit: line.enteredUnit,
    quantity: line.enteredQuantity,
    price: line.enteredPrice ?? line.price,
  };
}

/**
 * A caller without cost rights never saw the document's additional costs: `costs: null` tells the server to keep them
 * (an empty list would clear them).
 */
const toWire = (input: StockDocInput) => {
   
  const { costsHidden, ...rest } = input;
  return { ...rest, costs: costsHidden ? null : input.costs, lines: input.lines.map(toWireLine) };
};

export interface StockDocLine extends StockDocLineInput {
  /** Additional cost allocated to the line — decimal string. */
  allocated: string;
  /** Unit cost incl. allocated costs, rounded to the grosz — decimal string. */
  unitCost: string;
  /** Line value incl. allocated costs — decimal string. */
  value: string;
  /** Demo fallback for PZK when the batch is not in the batch store: quantity already issued on WZ. */
  issuedSeed?: { quantity: number; orders: number };
}

export interface StockDocCost {
  id: string;
  kind: AdditionalCostKind;
  /** Free-text addition (`Trans-Bałtyk, FV 4410`). */
  note?: string;
  /** Net amount — decimal string. */
  amount: string;
  key: CostAllocationKey;
}

export interface CostCorrection {
  costKind: AdditionalCostKind;
  /** Signed net amount of the correction — decimal string. */
  amount: string;
  key: CostAllocationKey;
}

/** What the entry forms edit and the save / post mutations receive. */
export interface StockDocInput {
  /** Existing draft id when continuing a draft. */
  id?: string;
  type: StockDocFormType;
  warehouseCode: string;
  /** MM: receiving warehouse. */
  targetWarehouseCode?: string;
  supplierName?: string;
  supplierDocNo?: string;
  /** ISO date (`2026-11-12`). */
  date: string;
  reason?: IssueReason | ReceiptReason;
  transport?: TransferTransport;
  note?: string;
  lines: StockDocLineInput[];
  costs: StockDocCost[];
  /** The server sent no costs (no cost right): they are kept on save, `costs: null` goes on the wire. */
  costsHidden?: boolean;
  /** PZK: corrected PZ number and the correction itself. */
  refDocNo?: string;
  correction?: CostCorrection;
  /** PZ / WZ only: the counterparty of the directory (a document of an order keeps the order's own). */
  counterpartyId?: string | null;
}

export interface StockDocument extends Omit<StockDocInput, 'type' | 'lines'> {
  /** Route param of SCR-310 = document number (drafts without a number: `draft-…`). */
  id: string;
  /** `{TYPE}/{WH}/{YYYY}/{MM}/{seq}`; `null` for a draft that was never numbered. */
  number: string | null;
  type: StockDocumentType;
  status: StockDocStatus;
  /** „Kontrahent / cel” column. */
  counterparty: string;
  orderNo?: string;
  lines: StockDocLine[];
  /** Net value incl. additional costs — decimal string. */
  value: string;
  createdBy: string;
  /** ISO instant. */
  postedAt?: string;
  postedBy?: string;
  /** S1 of SCR-310: WZ issued automatically at pickup. */
  autoCreated?: { tripNo: string };
  /** Id of the order the document belongs to (WS-2) — keys are absent for a document without one. */
  salesOrderId?: string | null;
  purchaseOrderId?: string | null;
  /** Number of that order (`ZS/2026/11/0003`). */
  tradeOrderNo?: string | null;
}

export interface RelatedDocument {
  id: string;
  number: string;
  type: StockDocumentType;
  status: StockDocStatus;
  kind: 'correction' | 'corrected' | 'issue' | 'transfer' | 'receipt' | 'writeOff';
  batchNo?: string;
  quantity?: number;
}

export interface StockDocumentDetail extends StockDocument {
  related: RelatedDocument[];
}

// ---------------------------------------------------------------- reference data (form selects)

export const WAREHOUSE_CODES = Object.keys(WAREHOUSE_NAMES);

/** Stock rows use the long catalogue name of the carton; documents use the Figma short one. */
const STOCK_NAME: Record<string, string> = {
  'Karton klapowy 600×400×400 mm, 5W': 'Karton klapowy 600×400×400 mm, 5-warstwowy',
};
const stockName = (productName: string) => STOCK_NAME[productName] ?? productName;
const sameProduct = (a: string, b: string) => stockName(a) === stockName(b);

/** Product of the fixture catalogue by (either spelling of) its name. */
const productByName = (productName: string) =>
  productFixtures.all().find(p => sameProduct(p.name, productName));

/** Short names used in the cost allocation table (Figma). */
const SHORT_NAMES: Record<string, string> = {
  'prd-folia': 'Folia stretch 23 µm',
  'prd-tasma': 'Taśma pakowa 48 mm',
  'prd-karton': 'Karton 600×400',
  'prd-chempol': 'ChemPol Pro 5 l',
  'prd-rekawice': 'Rękawice nitrylowe M',
};

/** Batch number prefix of a product (`F` → `F-2611-08`): first letter of the SKU. */
export const batchPrefixOf = (sku: string) => sku.trim().charAt(0).toUpperCase() || 'P';

// ---------------------------------------------------------------- money maths (integer grosze)

const toGr = (decimal: string | number) => Math.round(Number(decimal) * 100);
const fromGr = (grosze: number) => (grosze / 100).toFixed(2);

/**
 * Splits `total` grosze by `weights` so that the parts add up to the total exactly (largest-remainder
 * method) — the unit-cost preview of SCR-307 converges to the grosz.
 */
export function allocateGrosze(total: number, weights: number[]): number[] {
  const sum = weights.reduce((s, w) => s + w, 0);
  if (sum <= 0 || total === 0) return weights.map(() => 0);
  const sign = total < 0 ? -1 : 1;
  const abs = Math.abs(total);
  const exact = weights.map(w => (abs * w) / sum);
  const parts = exact.map(Math.floor);
  let left = abs - parts.reduce((s, p) => s + p, 0);
  const order = exact
    .map((e, i) => ({ i, frac: e - Math.floor(e) }))
    .sort((a, b) => b.frac - a.frac || a.i - b.i);
  for (let k = 0; left > 0; k = (k + 1) % order.length, left -= 1) parts[order[k]!.i]! += 1;
  return parts.map(p => p * sign);
}

/**
 * Goods value of a line in grosze. A line typed in an additional unit is valued exactly (entered quantity x entered
 * price, like the server's Costing): its base unit price is not a whole number of grosze (10,00 per 12 pcs).
 */
const goodsGr = (line: StockDocLineInput) =>
  line.enteredUnit && line.enteredQuantity != null && line.enteredPrice
    ? line.enteredQuantity * toGr(line.enteredPrice)
    : Math.round(line.quantity * toGr(line.price));

/** Goods value of a line (without additional costs) — decimal string, equal to what the server posts. */
export const lineGoodsValue = (line: StockDocLineInput) => fromGr(goodsGr(line));

const keyWeight = (line: StockDocLineInput, key: CostAllocationKey) =>
  key === 'weight' ? line.quantity * line.weightKgPerUnit : goodsGr(line) / 100;

/** Lines with allocated additional costs, cost-inclusive unit cost and value. */
export function priceLines(lines: StockDocLineInput[], costs: StockDocCost[]): StockDocLine[] {
  const allocated = lines.map(() => 0);
  costs.forEach(cost => {
    allocateGrosze(
      toGr(cost.amount),
      lines.map(l => keyWeight(l, cost.key))
    ).forEach((part, i) => {
      allocated[i]! += part;
    });
  });
  return lines.map((line, i) => {
    const goods = goodsGr(line);
    const value = goods + allocated[i]!;
    return {
      ...line,
      allocated: fromGr(allocated[i]!),
      unitCost: line.quantity > 0 ? fromGr(Math.round(value / line.quantity)) : line.price,
      value: fromGr(value),
    };
  });
}

export interface DocumentTotals {
  goods: string;
  costs: string;
  total: string;
  /** Sum of allocated costs minus the costs entered — `0.00` when reconciled. */
  difference: string;
}

export function documentTotals(lines: StockDocLineInput[], costs: StockDocCost[]): DocumentTotals {
  const priced = priceLines(lines, costs);
  const goods = lines.reduce((s, l) => s + goodsGr(l), 0);
  const costSum = costs.reduce((s, c) => s + toGr(c.amount), 0);
  const allocated = priced.reduce((s, l) => s + toGr(l.allocated), 0);
  return {
    goods: fromGr(goods),
    costs: fromGr(costSum),
    total: fromGr(goods + costSum),
    difference: fromGr(lines.length === 0 ? 0 : allocated - costSum),
  };
}

export interface AllocationRow {
  id: string;
  name: string;
  weightKg: number;
  value: string;
  share: number;
  allocated: string;
}

/** Rows of the CostAllocationTable preview for one additional cost (DLG-306, SCR-307, SCR-310). */
export function allocationRows(
  lines: StockDocLineInput[],
  amount: string,
  key: CostAllocationKey
): AllocationRow[] {
  const weights = lines.map(l => keyWeight(l, key));
  const sum = weights.reduce((s, w) => s + w, 0);
  const parts = allocateGrosze(toGr(amount || '0'), weights);
  return lines.map((line, i) => ({
    id: line.id,
    name: line.shortName,
    weightKg: Math.round(line.quantity * line.weightKgPerUnit * 100) / 100,
    value: fromGr(goodsGr(line)),
    share: sum > 0 ? weights[i]! / sum : 0,
    allocated: fromGr(parts[i]!),
  }));
}

export interface CorrectionEffectRow {
  id: string;
  batchNo: string;
  share: number;
  correction: string;
  newUnitCost: string;
  /** Part of the correction that lands in the COGS of already issued orders. */
  issuedPart: string;
  issuedOrders: number;
  issuedQuantity: number;
  receivedQuantity: number;
  /** Part that revalues the stock still on hand. */
  stockPart: string;
  /** Orders whose profit is recalculated (`orderNo` → added COGS). */
  orders: Array<{ orderNo: string; amount: string }>;
}

/** SCR-309 „Efekt korekty”: correction split per batch of the PZ, issued part vs stock part. */
export function correctionEffect(
  pz: StockDocument,
  correction: CostCorrection,
  batches: Batch[]
): CorrectionEffectRow[] {
  const weights = pz.lines.map(l => keyWeight(l, correction.key));
  const sum = weights.reduce((s, w) => s + w, 0);
  const parts = allocateGrosze(toGr(correction.amount || '0'), weights);
  return pz.lines.map((line, i) => {
    const batch = batches.find(b => b.batchNo === line.batchNo && b.receiptNo === pz.number);
    const issues = (batch?.movements ?? []).filter(m => m.documentType === 'WZ' && m.quantity < 0);
    const issuedQuantity = batch
      ? issues.reduce((s, m) => s - m.quantity, 0)
      : (line.issuedSeed?.quantity ?? 0);
    const perUnit = line.quantity > 0 ? parts[i]! / line.quantity : 0;
    const issuedPart = Math.round(perUnit * issuedQuantity);
    return {
      id: line.id,
      batchNo: line.batchNo,
      share: sum > 0 ? weights[i]! / sum : 0,
      correction: fromGr(parts[i]!),
      newUnitCost:
        line.quantity > 0
          ? fromGr(Math.round((toGr(line.value) + parts[i]!) / line.quantity))
          : line.unitCost,
      issuedPart: fromGr(issuedPart),
      issuedOrders: batch
        ? new Set(issues.map(m => m.orderNo ?? m.documentNo)).size
        : (line.issuedSeed?.orders ?? 0),
      issuedQuantity,
      receivedQuantity: line.quantity,
      stockPart: fromGr(parts[i]! - issuedPart),
      orders: issues
        .filter(m => m.orderNo)
        .map(m => ({ orderNo: m.orderNo!, amount: fromGr(Math.round(perUnit * -m.quantity)) })),
    };
  });
}

// ---------------------------------------------------------------- fixtures

const USER = 'Piotr Zieliński';
const at = (date: string, time: string) => `${date}T${time}:00+01:00`;

const line = (
  id: string,
  productName: string,
  batchNo: string,
  expiresAt: string | null,
  quantity: number,
  price: string
): StockDocLineInput => {
  const found = productByName(productName);
  return {
    id,
    productId: found?.id,
    productName: found?.name ?? productName,
    shortName: (found && SHORT_NAMES[found.id]) ?? productName,
    gtin: found?.gtin ?? undefined,
    unit: found?.baseUnitLabel ?? 'szt.',
    batchNo,
    expiresAt,
    quantity,
    price,
    weightKgPerUnit: found?.weightKg ?? 1,
  };
};

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const TASMA = 'Taśma pakowa 48 mm × 66 m, brązowa';
const KARTON = 'Karton klapowy 600×400×400 mm, 5-warstwowy';
const CHEMPOL = 'Środek czyszczący ChemPol Pro 5 l';
const REKAWICE = 'Rękawice nitrylowe M, 100 szt.';

interface SeedDoc extends Omit<StockDocument, 'id' | 'lines' | 'value' | 'createdBy' | 'costs' | 'number'> {
  number: string;
  lines: StockDocLineInput[];
  costs?: StockDocCost[];
  value?: string;
  issuedSeed?: Record<string, { quantity: number; orders: number }>;
}

function seedDoc({ lines, costs = [], value, issuedSeed, ...doc }: SeedDoc): StockDocument {
  const priced = priceLines(lines, costs).map(l => ({ ...l, issuedSeed: issuedSeed?.[l.batchNo] }));
  return {
    ...doc,
    id: doc.number,
    costs,
    lines: priced,
    value: value ?? documentTotals(lines, costs).total,
    createdBy: USER,
    postedBy: doc.status === 'DRAFT' ? undefined : (doc.postedBy ?? USER),
  };
}

const PZ_0042_LINES = [
  line('l1', FOLIA, 'F-2611-07', '2028-03-31', 1200, '12.40'),
  line('l2', TASMA, 'T-2611-02', null, 3600, '1.55'),
  line('l3', KARTON, 'K-2611-05', null, 1000, '3.10'),
];
const PZ_0042_COSTS: StockDocCost[] = [
  { id: 'c1', kind: 'TRANSPORT', note: 'Trans-Bałtyk, FV 4410', amount: '940.00', key: 'weight' },
  { id: 'c2', kind: 'INSURANCE', amount: '0.00', key: 'value' },
];

/** Figma SCR-306 rows (newest first). */
const INITIAL_DOCUMENTS: StockDocument[] = [
  seedDoc({
    number: 'WZ/SZC1/2026/11/0311',
    type: 'WZ',
    status: 'POSTED',
    warehouseCode: 'SZC1',
    counterparty: 'Hurtownia Bracia Nowak · ZAM/2026/11/0142',
    orderNo: 'ZAM/2026/11/0142',
    date: '2026-11-16',
    postedAt: at('2026-11-16', '08:15'),
    autoCreated: { tripNo: 'TR-0412' },
    lines: [
      line('l1', FOLIA, 'F-2611-07', '2028-03-31', 400, '12.90'),
      line('l2', CHEMPOL, 'C-2611-03', '2027-11-30', 120, '29.30'),
    ],
  }),
  seedDoc({
    number: 'WZ/SZC1/2026/11/0305',
    type: 'WZ',
    status: 'POSTED',
    warehouseCode: 'SZC1',
    counterparty: 'Elektro-Hurt Kraków · ZAM/2026/11/0131',
    orderNo: 'ZAM/2026/11/0131',
    date: '2026-11-14',
    postedAt: at('2026-11-14', '09:40'),
    lines: [line('l1', FOLIA, 'F-2611-07', '2028-03-31', 240, '12.90')],
  }),
  seedDoc({
    number: 'MM/SZC1/2026/11/0009',
    type: 'MM',
    status: 'POSTED',
    warehouseCode: 'SZC1',
    targetWarehouseCode: 'WAW1',
    transport: 'PLATFORM_TRIP',
    counterparty: 'SZC1 → WAW1 (przesunięcie)',
    date: '2026-11-13',
    postedAt: at('2026-11-13', '14:05'),
    lines: [line('l1', FOLIA, 'F-2611-07', '2028-03-31', 200, '12.90')],
  }),
  seedDoc({
    number: 'PZ/SZC1/2026/11/0042',
    type: 'PZ',
    status: 'POSTED',
    warehouseCode: 'SZC1',
    supplierName: 'Stretch-Pol sp. z o.o.',
    supplierDocNo: 'FV 1187/11/2026',
    counterparty: 'Stretch-Pol sp. z o.o. · FV 1187/11/2026',
    date: '2026-11-12',
    postedAt: at('2026-11-12', '10:42'),
    lines: PZ_0042_LINES,
    costs: PZ_0042_COSTS,
    issuedSeed: { 'T-2611-02': { quantity: 360, orders: 1 } },
  }),
  seedDoc({
    number: 'PZK/SZC1/2026/11/0003',
    type: 'PZK',
    status: 'DRAFT',
    warehouseCode: 'SZC1',
    counterparty: 'korekta do PZ/SZC1/2026/11/0042',
    refDocNo: 'PZ/SZC1/2026/11/0042',
    correction: { costKind: 'TRANSPORT', amount: '180.00', key: 'weight' },
    note: 'dopłata za transport (faktura korygująca Trans-Bałtyk 4410/K)',
    date: '2026-11-15',
    lines: PZ_0042_LINES,
    value: '180.00',
  }),
  seedDoc({
    number: 'PZ/SZC1/2026/11/0041',
    type: 'PZ',
    status: 'POSTED',
    warehouseCode: 'SZC1',
    supplierName: 'Chemia-Prod sp. z o.o.',
    supplierDocNo: 'FV 77/11',
    counterparty: 'Chemia-Prod sp. z o.o. · FV 77/11',
    date: '2026-11-10',
    postedAt: at('2026-11-10', '12:00'),
    lines: [
      line('l1', CHEMPOL, 'C-2611-03', '2027-11-30', 412, '29.40'),
      line('l2', TASMA, 'T-2611-01', '2030-11-30', 1081, '4.50'),
    ],
    costs: [{ id: 'c1', kind: 'TRANSPORT', amount: '482.70', key: 'value' }],
  }),
  seedDoc({
    number: 'RW/SZC1/2026/11/0004',
    type: 'RW',
    status: 'CANCELLED',
    warehouseCode: 'SZC1',
    reason: 'DAMAGE',
    counterparty: 'uszkodzenie przy rozładunku',
    date: '2026-11-09',
    postedAt: at('2026-11-09', '15:20'),
    lines: [line('l1', KARTON, 'K-2611-05', null, 20, '3.10')],
  }),
];

export const documentFixtures = createFixtureCollection<StockDocument>(() => INITIAL_DOCUMENTS);

/** Figma demo drafts (`?scenario=demo` and the X-state scenarios preload them into the forms). */
export const DEMO_INPUTS: Record<Exclude<StockDocFormType, 'PZK' | 'WZ'>, StockDocInput> = {
  PZ: {
    type: 'PZ',
    warehouseCode: 'SZC1',
    supplierName: 'Stretch-Pol sp. z o.o.',
    supplierDocNo: 'FV 1187/11/2026',
    date: '2026-11-12',
    lines: PZ_0042_LINES,
    costs: PZ_0042_COSTS,
  },
  MM: {
    type: 'MM',
    warehouseCode: 'SZC1',
    targetWarehouseCode: 'WAW1',
    transport: 'PLATFORM_TRIP',
    date: '2026-11-22',
    lines: [
      line('l1', KARTON, 'K-2611-05', null, 120, '4.10'),
      line('l2', REKAWICE, 'R-2610-11', null, 40, '16.20'),
    ],
    costs: [],
  },
  RW: {
    type: 'RW',
    warehouseCode: 'SZC1',
    reason: 'DAMAGE',
    date: '2026-11-22',
    lines: [line('l1', KARTON, 'K-2611-05', null, 20, '3.10')],
    costs: [],
  },
  PW: {
    type: 'PW',
    warehouseCode: 'SZC1',
    reason: 'SURPLUS',
    date: '2026-11-22',
    lines: [line('l1', TASMA, 'T-2611-03', null, 48, '1.55')],
    costs: [],
  },
};

/** Documents that exist only as references in the batch store (older receipts / issues). */
function derivedDocuments(stored: StockDocument[]): StockDocument[] {
  const known = new Set(stored.map(d => d.id));
  const byNumber = new Map<string, StockDocument>();
  const ensure = (movement: BatchMovement, batch: Batch): StockDocument => {
    let doc = byNumber.get(movement.documentNo);
    if (!doc) {
      doc = {
        id: movement.documentNo,
        number: movement.documentNo,
        type: movement.documentType,
        status: 'POSTED',
        warehouseCode: batch.warehouseCode,
        supplierName: movement.documentType === 'PZ' ? batch.supplierName : undefined,
        counterparty: movement.documentType === 'PZ' ? batch.supplierName : movement.target,
        orderNo: movement.orderNo,
        date: movement.at.slice(0, 10),
        postedAt: movement.at,
        postedBy: USER,
        createdBy: USER,
        lines: [],
        costs: [],
        value: '0.00',
      };
      byNumber.set(movement.documentNo, doc);
    }
    return doc;
  };
  batchFixtures.all().forEach(batch => {
    batch.movements.forEach(movement => {
      if (known.has(movement.documentNo)) return;
      const doc = ensure(movement, batch);
      const quantity = Math.abs(movement.quantity);
      const [priced] = priceLines(
        [
          {
            ...line(`l${doc.lines.length + 1}`, batch.productName, batch.batchNo, batch.expiresAt, quantity, movement.unitCost),
          },
        ],
        []
      );
      doc.lines.push(priced!);
      doc.value = fromGr(toGr(doc.value) + toGr(priced!.value));
    });
  });
  return [...byNumber.values()];
}

function allDocuments(): StockDocument[] {
  const stored = documentFixtures.all();
  return [...stored, ...derivedDocuments(stored)].sort(
    (a, b) => (b.postedAt ?? b.date).localeCompare(a.postedAt ?? a.date) || b.id.localeCompare(a.id)
  );
}

function relatedOf(doc: StockDocument, all: StockDocument[]): RelatedDocument[] {
  const related = new Map<string, RelatedDocument>();
  const add = (other: StockDocument | undefined, extra: Omit<RelatedDocument, 'id' | 'number' | 'type' | 'status'>) => {
    if (!other || other.id === doc.id || related.has(other.id) || !other.number) return;
    related.set(other.id, { id: other.id, number: other.number, type: other.type, status: other.status, ...extra });
  };
  all.filter(d => d.refDocNo === doc.number).forEach(d => add(d, { kind: 'correction' }));
  if (doc.refDocNo) add(all.find(d => d.number === doc.refDocNo), { kind: 'corrected' });
  const batches = batchFixtures.all();
  if (doc.type === 'PZ' || doc.type === 'PW') {
    batches
      .filter(b => b.receiptNo === doc.number)
      .forEach(batch =>
        [...batch.movements]
          .filter(m => m.quantity < 0)
          .reverse()
          .forEach(m =>
            add(all.find(d => d.number === m.documentNo), {
              kind: m.documentType === 'MM' ? 'transfer' : m.documentType === 'RW' ? 'writeOff' : 'issue',
              batchNo: batch.batchNo,
              quantity: -m.quantity,
            })
          )
      );
  } else if (doc.type !== 'PZK') {
    doc.lines.forEach(l => {
      const batch = batches.find(b => b.batchNo === l.batchNo);
      if (batch) add(all.find(d => d.number === batch.receiptNo), { kind: 'receipt', batchNo: batch.batchNo });
    });
  }
  return [...related.values()];
}

const reject = (status: number, code: string, detail: string, fields: Record<string, string | number> = {}) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, message: String(message) })),
  });

const pad = (n: number, size = 2) => String(n).padStart(size, '0');

function nextNumber(type: StockDocumentType, warehouseCode: string, date: string): string {
  const prefix = `${type}/${warehouseCode}/${date.slice(0, 4)}/${date.slice(5, 7)}/`;
  const max = allDocuments()
    .filter(d => d.number?.startsWith(prefix))
    .reduce((m, d) => Math.max(m, Number(d.number!.slice(prefix.length)) || 0), 0);
  return `${prefix}${pad(max + 1, 4)}`;
}

/** „Kontrahent / cel” text of RW / PW rows (fixture data is Polish, like the rest of the demo set). */
const REASON_TEXT: Record<IssueReason | ReceiptReason, string> = {
  DAMAGE: 'uszkodzenie',
  EXPIRED: 'przeterminowanie',
  INTERNAL_USE: 'zużycie wewnętrzne',
  SAMPLES: 'próbki dla klientów',
  PRODUCTION_RETURN: 'zwrot z produkcji',
  SURPLUS: 'nadwyżka',
  REPACK: 'przepakowanie',
};

function counterpartyOf(input: StockDocInput): string {
  const chosen = input.counterpartyId ? counterpartyFixtures.find(c => c.id === input.counterpartyId) : undefined;
  if ((input.type === 'WZ' || input.type === 'PZ') && chosen) return chosen.name;
  switch (input.type) {
    case 'PZ':
      return [input.supplierName, input.supplierDocNo].filter(Boolean).join(' · ');
    case 'MM':
      return `${input.warehouseCode} → ${input.targetWarehouseCode ?? '?'} (przesunięcie)`;
    case 'PZK':
      return `korekta do ${input.refDocNo ?? ''}`;
    default:
      return input.note ?? (input.reason ? REASON_TEXT[input.reason] : '');
  }
}

/** PZK lines = batches of the corrected PZ with the new unit cost; line value = allocated correction. */
function correctionLines(input: StockDocInput): StockDocLine[] {
  const pz = allDocuments().find(d => d.number === input.refDocNo && d.type === 'PZ');
  if (!pz || !input.correction) return priceLines(input.lines, []);
  const effect = correctionEffect(pz, input.correction, batchFixtures.all());
  return pz.lines.map((l, i) => ({
    ...l,
    allocated: effect[i]!.correction,
    unitCost: effect[i]!.newUnitCost,
    value: effect[i]!.correction,
  }));
}

function toDocument(input: StockDocInput, status: StockDocStatus, user: string): StockDocument {
  const existing = input.id ? documentFixtures.find(d => d.id === input.id) : undefined;
  const number = status === 'DRAFT'
    ? (existing?.number ?? null)
    : (existing?.number ?? nextNumber(input.type, input.warehouseCode, input.date));
  const lines =
    input.type === 'PZK' ? correctionLines(input) : priceLines(input.lines, input.type === 'PZ' ? input.costs : []);
  return {
    ...input,
    costs: input.type === 'PZ' ? input.costs : [],
    id: number ?? existing?.id ?? `draft-${Date.now().toString(36)}`,
    number,
    status,
    counterparty: counterpartyOf(input),
    lines,
    value:
      input.type === 'PZK'
        ? (input.correction?.amount ?? '0.00').replace(/^\+/, '')
        : documentTotals(input.lines, input.type === 'PZ' ? input.costs : []).total,
    createdBy: existing?.createdBy ?? user,
    postedAt: status === 'POSTED' ? new Date().toISOString() : undefined,
    postedBy: status === 'POSTED' ? user : undefined,
  };
}

const monthOf = (isoDate: string) => isoDate.slice(0, 7);
const currentMonth = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Warsaw', year: 'numeric', month: '2-digit' })
    .format(new Date())
    .slice(0, 7);

/** Receipt line → batch store + stock (PF-05). The same batch from the same supplier is summed (DLG-305 hint). */
function receiveLine(doc: StockDocument, l: StockDocLine) {
  const existing = batchFixtures.find(b => b.batchNo === l.batchNo);
  const productName = stockName(l.productName);
  if (!existing) {
    receiveBatchFixture({
      batchNo: l.batchNo,
      productName,
      gtin: l.gtin,
      warehouseCode: doc.warehouseCode,
      receiptNo: doc.number!,
      receivedAt: doc.postedAt,
      supplierName: doc.supplierName ?? 'przychód wewnętrzny',
      expiresAt: l.expiresAt,
      quantity: l.quantity,
      unitCost: l.unitCost,
    });
    return;
  }
  batchFixtures.update(
    b => b.id === existing.id,
    b => ({
      ...b,
      received: b.received + l.quantity,
      onHand: b.onHand + l.quantity,
      status: b.status === 'CONSUMED' ? 'ACTIVE' : b.status,
      movements: [
        ...b.movements,
        {
          id: `${b.batchNo}-${b.movements.length}`,
          at: doc.postedAt!,
          documentNo: doc.number!,
          documentType: doc.type,
          target: `przyjęcie od ${doc.supplierName ?? 'przychód wewnętrzny'}`,
          targetShort: doc.supplierName ?? doc.type,
          quantity: l.quantity,
          balanceAfter: b.onHand + l.quantity,
          unitCost: l.unitCost,
        },
      ],
    })
  );
  const added = l.quantity * Number(l.unitCost);
  stockFixtures.update(
    s => s.batches.some(b => b.batchNo === l.batchNo) && s.warehouseCode === existing.warehouseCode,
    s => ({
      ...s,
      onHand: s.onHand + l.quantity,
      value: (Number(s.value) + added).toFixed(2),
      batches: s.batches.map(b => (b.batchNo === l.batchNo ? { ...b, onHand: b.onHand + l.quantity } : b)),
    })
  );
}

/** Issue line (RW / MM) → batch movement + stock decrease; MM adds „w drodze” at the target warehouse. */
function issueLine(doc: StockDocument, l: StockDocLine) {
  const batch = batchFixtures.find(b => b.batchNo === l.batchNo);
  if (!batch) return;
  const balance = batch.onHand - l.quantity;
  batchFixtures.update(
    b => b.id === batch.id,
    b => ({
      ...b,
      onHand: balance,
      blocked: Math.min(b.blocked, balance),
      status: balance === 0 ? 'CONSUMED' : b.status,
      movements: [
        ...b.movements,
        {
          id: `${b.batchNo}-${b.movements.length}`,
          at: doc.postedAt!,
          documentNo: doc.number!,
          documentType: doc.type,
          target: doc.counterparty,
          targetShort: doc.targetWarehouseCode ?? doc.type,
          quantity: -l.quantity,
          balanceAfter: balance,
          unitCost: b.unitCost,
        },
      ],
    })
  );
  stockFixtures.update(
    s => s.batches.some(b => b.batchNo === l.batchNo) && s.warehouseCode === doc.warehouseCode,
    s => ({
      ...s,
      onHand: Math.max(0, s.onHand - l.quantity),
      value: Math.max(0, Number(s.value) - l.quantity * Number(batch.unitCost)).toFixed(2),
      batches: s.batches.map(b =>
        b.batchNo === l.batchNo ? { ...b, onHand: Math.max(0, b.onHand - l.quantity) } : b
      ),
    })
  );
  if (doc.type === 'MM' && doc.targetWarehouseCode) {
    stockFixtures.update(
      s => sameProduct(s.productName, l.productName) && s.warehouseCode === doc.targetWarehouseCode,
      s => ({ ...s, inTransit: (s.inTransit ?? 0) + l.quantity })
    );
  }
}

function validateForPosting(input: StockDocInput) {
  const scenario = fixtureScenario();
  const existing = input.id ? documentFixtures.find(d => d.id === input.id) : undefined;
  if (scenario === 'alreadyPosted' || (existing && existing.status !== 'DRAFT')) {
    throw reject(409, 'DOCUMENT_ALREADY_POSTED', 'Document already posted');
  }
  if (scenario === 'periodClosed' || monthOf(input.date) < currentMonth()) {
    throw reject(422, 'COSTING_PERIOD_CLOSED', 'Costing period closed', {
      period: scenario === 'periodClosed' && monthOf(input.date) >= currentMonth() ? '2026-10' : monthOf(input.date),
    });
  }
  if (input.type === 'PZK') {
    const pz = allDocuments().find(d => d.number === input.refDocNo && d.type === 'PZ');
    if (!pz || pz.status !== 'POSTED' || !input.correction || toGr(input.correction.amount) === 0) {
      throw reject(422, 'DOCUMENT_INVALID', 'Invalid correction', { reason: 'correction' });
    }
    return;
  }
  if (input.lines.length === 0) throw reject(422, 'DOCUMENT_INVALID', 'No lines', { reason: 'empty' });
  if (scenario === 'invalid') {
    throw reject(422, 'DOCUMENT_INVALID', 'Invalid row', { row: Math.min(2, input.lines.length), reason: 'quantity' });
  }
  input.lines.forEach((l, i) => {
    if (l.quantity <= 0 || !l.batchNo.trim()) {
      throw reject(422, 'DOCUMENT_INVALID', 'Invalid row', { row: i + 1, reason: 'required' });
    }
  });
  if (input.type === 'RW' || input.type === 'MM' || input.type === 'WZ') {
    if (input.type === 'MM' && (!input.targetWarehouseCode || input.targetWarehouseCode === input.warehouseCode)) {
      throw reject(422, 'DOCUMENT_INVALID', 'Invalid target warehouse', { reason: 'target' });
    }
    input.lines.forEach((l, i) => {
      const batch = batchFixtures.find(b => b.batchNo === l.batchNo);
      if (scenario === 'batchConsumed' || (batch && (batch.status === 'CONSUMED' || batch.onHand === 0))) {
        throw reject(409, 'BATCH_ALREADY_CONSUMED', 'Batch already consumed', { row: i + 1, batch: l.batchNo });
      }
      if (batch && l.quantity > batch.onHand - batch.blocked) {
        throw reject(422, 'DOCUMENT_INVALID', 'Quantity above batch stock', { row: i + 1, reason: 'quantity' });
      }
    });
  }
}

function applyPosting(doc: StockDocument) {
  if (doc.type === 'PZ' || doc.type === 'PW') doc.lines.forEach(l => receiveLine(doc, l));
  if (doc.type === 'RW' || doc.type === 'MM' || doc.type === 'WZ') doc.lines.forEach(l => issueLine(doc, l));
  if (doc.type === 'PZK' && doc.correction) {
    const pz = allDocuments().find(d => d.number === doc.refDocNo);
    if (!pz) return;
    correctionEffect(pz, doc.correction, batchFixtures.all()).forEach(row => {
      batchFixtures.update(
        b => b.batchNo === row.batchNo && b.receiptNo === pz.number,
        b => ({
          ...b,
          unitCost: row.newUnitCost,
          pendingCostDelta: undefined,
          costCorrections: (b.costCorrections ?? 0) + 1,
        })
      );
    });
  }
}

// ---------------------------------------------------------------- queries

export function useStockDocumentsQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.documents(tenant), fixtureScenario()],
    queryFn: async (): Promise<StockDocument[]> => {
      if (!fixturesEnabled()) return http<StockDocument[]>('/api/v1/inventory/documents'); // TODO(api)
      return fixtureResponse(() => (fixtureScenario() === 'empty' ? [] : allDocuments()));
    },
  });
}

/** One document with related documents; `null` when the number is unknown. */
/**
 * The server cuts every money field from the answer for a caller who may not see costs (a warehouse operator): the
 * keys are absent, not null. Fills them with neutral values so the screens render; they hide the cost columns
 * themselves (`stock.viewCost`).
 */
export function withoutCostGaps<T extends StockDocument>(doc: T): T {
  return {
    ...doc,
    value: doc.value ?? '0.00',
    costs: doc.costs ?? [],
    costsHidden: doc.costs == null ? true : undefined,
    lines: (doc.lines ?? []).map(l => ({
      ...l,
      price: l.price ?? '0.00',
      priceHidden: l.price == null ? true : undefined,
      allocated: l.allocated ?? '0.00',
      unitCost: l.unitCost ?? '0.00',
      value: l.value ?? '0.00',
    })),
  };
}

/**
 * A saved draft keeps its lines as typed: the unit is the CODE of an additional unit (`opak`), the quantity and the
 * price are per that unit (the server converts to the base unit only when the document is posted). The form works
 * with the entered* fields, so a reopened draft line is rebuilt from the product's units.
 */
export async function restoreEnteredUnits<L extends StockDocLineInput>(lines: L[]): Promise<L[]> {
  const base = '/api/v1/inventory/products';
  const ids = [...new Set(lines.filter(l => l.productId && !l.enteredUnit).map(l => l.productId!))];
  const info = new Map<string, { baseLabel: string; units: ProductUnitView[] } | null>(
    await Promise.all(
      ids.map(async (id): Promise<[string, { baseLabel: string; units: ProductUnitView[] } | null]> => {
        try {
          const [product, units] = await Promise.all([
            http<ProductView>(`${base}/${encodeURIComponent(id)}`),
            http<ProductUnitView[]>(`${base}/${encodeURIComponent(id)}/units`),
          ]);
          return [id, { baseLabel: product.baseUnitLabel, units }];
        } catch {
          return [id, null];
        }
      })
    )
  );
  return lines.map(line => {
    const extra = info.get(line.productId ?? '')?.units.find(u => u.unitCode === line.unit);
    if (!line.productId || line.enteredUnit || !extra) return line;
    return {
      ...line,
      unit: info.get(line.productId)!.baseLabel,
      enteredQuantity: line.quantity,
      enteredUnit: extra.unitCode,
      enteredUnitLabel: extra.label,
      enteredPrice: line.price,
      quantity: line.quantity * extra.factor,
      price: (Number(line.price) / extra.factor).toFixed(4),
    };
  });
}

export function useStockDocumentQuery(docId: string | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(docId),
    queryKey: [...queryKeys.warehouse.documents(tenant), 'detail', docId, fixtureScenario()],
    queryFn: async (): Promise<StockDocumentDetail | null> => {
      if (!fixturesEnabled()) {
        const doc = await http<StockDocumentDetail>(`/api/v1/inventory/documents/${encodeURIComponent(docId!)}`); // TODO(api)
        const safe = withoutCostGaps(doc);
        return safe.status === 'DRAFT' ? { ...safe, lines: await restoreEnteredUnits(safe.lines) } : safe;
      }
      return fixtureResponse(() => {
        const all = allDocuments();
        const doc = all.find(d => d.id === docId);
        if (!doc) return null;
        const scenario = fixtureScenario();
        return {
          ...doc,
          status: scenario === 'cancelled' ? 'CANCELLED' : doc.status,
          autoCreated: scenario === 'autoWz' ? { tripNo: 'TR-0412' } : doc.autoCreated,
          related: relatedOf(doc, all),
        };
      });
    },
  });
}

function useInvalidateDocuments() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.documents(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.batches(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
      // posting a WZ / PZ of an order moves the order (issued / received quantities, status) and the reports
      queryClient.invalidateQueries({ queryKey: queryKeys.trade.salesOrders(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.trade.purchaseOrders(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.trade.counterparties(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.trade.reports(tenant) }),
    ]);
}

/** SCR-307.03 Zapisz szkic — the draft is kept server-side (82 §„Черновики мастеров”). */
export function useSaveStockDocumentDraftMutation() {
  const invalidate = useInvalidateDocuments();
  return useMutation({
    mutationFn: async ({ input, user }: { input: StockDocInput; user: string }): Promise<StockDocument> => {
      if (!fixturesEnabled()) {
        return http<StockDocument>('/api/v1/inventory/documents/drafts', { method: 'PUT', body: toWire(input) }); // TODO(api)
      }
      return fixtureResponse(() => {
        const existing = input.id ? documentFixtures.find(d => d.id === input.id) : undefined;
        if (existing && existing.status !== 'DRAFT') {
          throw reject(409, 'DOCUMENT_ALREADY_POSTED', 'Document already posted');
        }
        return documentFixtures.upsert(toDocument(input, 'DRAFT', user), d => d.id);
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-307.01 Zatwierdź — numbers the document, makes it immutable and applies the stock effects. */
export function usePostStockDocumentMutation() {
  const invalidate = useInvalidateDocuments();
  return useMutation({
    mutationFn: async ({ input, user }: { input: StockDocInput; user: string }): Promise<StockDocument> => {
      if (!fixturesEnabled()) {
        return http<StockDocument>('/api/v1/inventory/documents', { method: 'POST', body: toWire(input) }); // TODO(api)
      }
      return fixtureResponse(() => {
        validateForPosting(input);
        const doc = toDocument(input, 'POSTED', user);
        if (input.id && input.id !== doc.id) {
          documentFixtures.set(documentFixtures.all().filter(d => d.id !== input.id));
        }
        const stored = documentFixtures.upsert(doc, d => d.id);
        applyPosting(stored);
        return stored;
      });
    },
    onSuccess: invalidate,
  });
}

/** SCR-310.02 Storno (DLG-011): the document stays in the journal as cancelled. */
export function useCancelStockDocumentMutation() {
  const invalidate = useInvalidateDocuments();
  return useMutation({
    mutationFn: async ({ id, reason }: { id: string; reason?: string }) => {
      if (!fixturesEnabled()) {
        return http(`/api/v1/inventory/documents/${encodeURIComponent(id)}/cancel`, {
          method: 'POST',
          body: { reason },
        }); // TODO(api)
      }
      return fixtureResponse(() => {
        const doc = allDocuments().find(d => d.id === id);
        if (!doc) throw reject(404, 'NOT_FOUND', 'Document not found');
        // TODO(api): the reversing stock movements are booked by the backend; fixtures only flip the status.
        return documentFixtures.upsert({ ...doc, status: 'CANCELLED' }, d => d.id);
      });
    },
    onSuccess: invalidate,
  });
}

/** Batches that can be issued from a warehouse (DLG-305 for RW / MM). */
export function useIssuableBatchesQuery(warehouseCode: string, enabled: boolean) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: [...queryKeys.warehouse.batches(tenant), 'issuable', warehouseCode],
    queryFn: async (): Promise<Batch[]> => {
      if (!fixturesEnabled()) {
        return http<Batch[]>(`/api/v1/inventory/batches?warehouse=${encodeURIComponent(warehouseCode)}`); // TODO(api)
      }
      return fixtureResponse(() => batchFixtures.all().filter(b => b.warehouseCode === warehouseCode));
    },
  });
}

/** Batches of a PZ for the PZK effect preview. */
export function useDocumentBatchesQuery(enabled: boolean) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: [...queryKeys.warehouse.batches(tenant), 'for-documents'],
    queryFn: async (): Promise<Batch[]> => {
      if (!fixturesEnabled()) return http<Batch[]>('/api/v1/inventory/batches'); // TODO(api)
      return fixtureResponse(() => batchFixtures.all());
    },
  });
}

/** `F` + date → `F-2611-08`: next free batch number suggestion for a receipt line. */
export function suggestBatchNo(prefix: string, date: string, taken: string[]): string {
  const stem = `${prefix}-${date.slice(2, 4)}${date.slice(5, 7)}-`;
  const used = [...(fixturesEnabled() ? batchFixtures.all().map(b => b.batchNo) : []), ...taken]
    .filter(n => n.startsWith(stem))
    .map(n => Number(n.slice(stem.length)) || 0);
  return `${stem}${pad(Math.max(0, ...used) + 1)}`;
}

/** Number a document would get when posted now; `null` with the real API (the backend assigns it). */
export function previewDocumentNumber(input: Pick<StockDocInput, 'id' | 'type' | 'warehouseCode' | 'date'>): string | null {
  if (!fixturesEnabled()) return null;
  const existing = input.id ? documentFixtures.find(d => d.id === input.id) : undefined;
  return existing?.number ?? nextNumber(input.type, input.warehouseCode, input.date);
}
