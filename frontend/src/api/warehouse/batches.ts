import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { stockFixtures } from './fixtures';

// ================================================================ SCR-303 Partie / SCR-304 Partia — śledzenie
// TODO(api): no batch endpoints in the backend yet; fixture mode serves the Figma demo data.

/** Batch machine (82 SCR-303): „Kończy się termin” is derived from `expiresAt`, not a status. */
/** `RECALLED` (BL-50) is terminal: never reservable again, free stock blocked. */
export type BatchStatus = 'ACTIVE' | 'BLOCKED' | 'CONSUMED' | 'RECALLED';
export type StockDocumentType = 'PZ' | 'PZK' | 'WZ' | 'MM' | 'RW' | 'PW' | 'INW';

export interface BatchMovement {
  id: string;
  /** ISO instant. */
  at: string;
  /** Document number = SCR-310 route param (`PZ/SZC1/2026/11/0042`). */
  documentNo: string;
  documentType: StockDocumentType;
  /** „Zamówienie / cel” column (`ZAM/2026/11/0142 · Hurtownia Bracia Nowak`, `SZC1 → WAW1`). */
  target: string;
  /** Short counterparty for the trace node caption (`Bracia Nowak`, `WAW1`). */
  targetShort: string;
  /** Order behind a WZ (trace node → SCR-214, recall list). */
  orderNo?: string;
  buyerName?: string;
  /** WZ only: `false` while the shipment is still on the way (DLG-304 status). */
  delivered?: boolean;
  /** Signed quantity (`+1200`, `-400`). */
  quantity: number;
  balanceAfter: number;
  /** Unit cost at the time of the movement — decimal string (💰). */
  unitCost: string;
}

export interface Batch {
  /** Route param of SCR-304 = batch number. */
  id: string;
  batchNo: string;
  productName: string;
  gtin?: string;
  warehouseCode: string;
  warehouseName: string;
  /** Receipt document (PZ) number. */
  receiptNo: string;
  /** ISO instant of the receipt. */
  receivedAt: string;
  supplierName: string;
  /** ISO date; `null` = no expiry. */
  expiresAt: string | null;
  location: string;
  /** Quantity received on the PZ. */
  received: number;
  onHand: number;
  blocked: number;
  blockReason?: string;
  /** Decimal string in PLN (💰). */
  unitCost: string;
  /** Draft PZK delta per unit (decimal string, signed) shown on the cost KPI. */
  pendingCostDelta?: string;
  /** Applied PZK corrections (number of documents). */
  costCorrections?: number;
  status: BatchStatus;
  movements: BatchMovement[];
  /** ISO instant of the recall (BL-50); absent while not recalled. */
  recalledAt?: string;
  recallReason?: string;
}

export const WAREHOUSE_NAMES: Record<string, string> = {
  SZC1: 'Magazyn Szczecin',
  WAW1: 'Magazyn Warszawa',
};

const at = (date: string, time: string) => `${date}T${time}:00+01:00`;

interface SeedInput {
  batchNo: string;
  productName: string;
  gtin: string;
  warehouseCode: string;
  receiptNo: string;
  receivedAt: string;
  supplierName: string;
  expiresAt: string | null;
  location: string;
  received: number;
  onHand: number;
  blocked?: number;
  blockReason?: string;
  unitCost: string;
  pendingCostDelta?: string;
  status?: BatchStatus;
  movements?: Array<Omit<BatchMovement, 'id' | 'balanceAfter' | 'unitCost'>>;
}

function seedBatch(input: SeedInput): Batch {
  let balance = input.received;
  const receipt: BatchMovement = {
    id: `${input.batchNo}-0`,
    at: input.receivedAt,
    documentNo: input.receiptNo,
    documentType: 'PZ',
    target: `przyjęcie od ${input.supplierName}`,
    targetShort: input.supplierName,
    quantity: input.received,
    balanceAfter: balance,
    unitCost: input.unitCost,
  };
  const rest = (input.movements ?? []).map((m, i) => {
    balance += m.quantity;
    return {
      ...m,
      id: `${input.batchNo}-${i + 1}`,
      balanceAfter: balance,
      unitCost: input.unitCost,
    };
  });
  return {
    id: input.batchNo,
    batchNo: input.batchNo,
    productName: input.productName,
    gtin: input.gtin,
    warehouseCode: input.warehouseCode,
    warehouseName: WAREHOUSE_NAMES[input.warehouseCode] ?? input.warehouseCode,
    receiptNo: input.receiptNo,
    receivedAt: input.receivedAt,
    supplierName: input.supplierName,
    expiresAt: input.expiresAt,
    location: input.location,
    received: input.received,
    onHand: input.onHand,
    blocked: input.blocked ?? 0,
    blockReason: input.blockReason,
    unitCost: input.unitCost,
    pendingCostDelta: input.pendingCostDelta,
    status: input.status ?? 'ACTIVE',
    movements: [receipt, ...rest],
  };
}

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const CHEMPOL = 'Środek czyszczący ChemPol Pro 5 l';
const TASMA = 'Taśma pakowa 48 mm × 66 m, brązowa';
const KARTON = 'Karton klapowy 600×400×400 mm, 5-warstwowy';

/** Figma SCR-303 / SCR-304 rows first, then the remaining batches of the SCR-302 stock rows. */
const INITIAL_BATCHES: Batch[] = [
  seedBatch({
    batchNo: 'F-2611-07',
    productName: FOLIA,
    gtin: '5901234123457',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/11/0042',
    receivedAt: at('2026-11-12', '10:20'),
    supplierName: 'Stretch-Pol sp. z o.o.',
    expiresAt: '2028-03-31',
    location: 'A-03-2',
    received: 1200,
    onHand: 360,
    unitCost: '12.90',
    pendingCostDelta: '0.10',
    movements: [
      {
        at: at('2026-11-13', '14:05'),
        documentNo: 'MM/SZC1/2026/11/0009',
        documentType: 'MM',
        target: 'SZC1 → WAW1',
        targetShort: 'WAW1',
        quantity: -200,
      },
      {
        at: at('2026-11-14', '09:40'),
        documentNo: 'WZ/SZC1/2026/11/0305',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0131 · Elektro-Hurt Kraków',
        targetShort: 'Elektro-Hurt',
        orderNo: 'ZAM/2026/11/0131',
        buyerName: 'Elektro-Hurt Kraków',
        quantity: -240,
      },
      {
        at: at('2026-11-16', '08:15'),
        documentNo: 'WZ/SZC1/2026/11/0311',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0142 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/11/0142',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -400,
      },
    ],
  }),
  seedBatch({
    batchNo: 'C-2610-22',
    productName: CHEMPOL,
    gtin: '5907771234561',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/10/0031',
    receivedAt: at('2026-10-22', '11:10'),
    supplierName: 'Chemia-Prod sp. z o.o.',
    expiresAt: '2026-12-10',
    location: 'C-11-1',
    received: 240,
    onHand: 96,
    unitCost: '29.40',
    movements: [
      {
        at: at('2026-11-05', '12:30'),
        documentNo: 'WZ/SZC1/2026/11/0288',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0118 · Delikatesy Pod Zegarem',
        targetShort: 'Delikatesy',
        orderNo: 'ZAM/2026/11/0118',
        buyerName: 'Delikatesy Pod Zegarem',
        quantity: -72,
      },
      {
        at: at('2026-11-16', '08:15'),
        documentNo: 'WZ/SZC1/2026/11/0311',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0142 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/11/0142',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -72,
      },
    ],
  }),
  seedBatch({
    batchNo: 'C-2609-14',
    productName: CHEMPOL,
    gtin: '5907771234561',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/09/0018',
    receivedAt: at('2026-09-14', '09:00'),
    supplierName: 'Chemia-Prod sp. z o.o.',
    expiresAt: '2027-09-30',
    location: 'C-12-1',
    received: 120,
    onHand: 24,
    blocked: 24,
    blockReason: 'Kontrola jakości — podejrzenie nieszczelnych opakowań',
    unitCost: '29.10',
    status: 'BLOCKED',
    movements: [
      {
        at: at('2026-10-02', '10:45'),
        documentNo: 'WZ/SZC1/2026/10/0241',
        documentType: 'WZ',
        target: 'ZAM/2026/10/0097 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/10/0097',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -96,
      },
    ],
  }),
  seedBatch({
    batchNo: 'T-2608-02',
    productName: TASMA,
    gtin: '5901234567012',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/08/0009',
    receivedAt: at('2026-08-04', '13:20'),
    supplierName: 'Tape-Pack sp. z o.o.',
    expiresAt: null,
    location: 'D-01-2',
    received: 720,
    onHand: 0,
    unitCost: '1.85',
    status: 'CONSUMED',
    movements: [
      {
        at: at('2026-09-18', '08:30'),
        documentNo: 'WZ/SZC1/2026/09/0204',
        documentType: 'WZ',
        target: 'ZAM/2026/09/0064 · Elektro-Hurt Kraków',
        targetShort: 'Elektro-Hurt',
        orderNo: 'ZAM/2026/09/0064',
        buyerName: 'Elektro-Hurt Kraków',
        quantity: -360,
      },
      {
        at: at('2026-10-20', '15:10'),
        documentNo: 'WZ/SZC1/2026/10/0263',
        documentType: 'WZ',
        target: 'ZAM/2026/10/0109 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/10/0109',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -360,
      },
    ],
  }),
  seedBatch({
    batchNo: 'F-2610-02',
    productName: FOLIA,
    gtin: '5901234123457',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/10/0027',
    receivedAt: at('2026-10-06', '09:35'),
    supplierName: 'Stretch-Pol sp. z o.o.',
    expiresAt: '2028-10-31',
    location: 'A-03-1',
    received: 12,
    onHand: 12,
    unitCost: '12.60',
  }),
  seedBatch({
    batchNo: 'C-2611-03',
    productName: CHEMPOL,
    gtin: '5907771234561',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/11/0041',
    receivedAt: at('2026-11-10', '12:00'),
    supplierName: 'Chemia-Prod sp. z o.o.',
    expiresAt: '2027-11-30',
    location: 'C-11-2',
    received: 460,
    onHand: 412,
    unitCost: '29.40',
    movements: [
      {
        at: at('2026-11-16', '08:15'),
        documentNo: 'WZ/SZC1/2026/11/0311',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0142 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/11/0142',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -48,
      },
    ],
  }),
  seedBatch({
    batchNo: 'T-2611-01',
    productName: TASMA,
    gtin: '5901234567012',
    warehouseCode: 'SZC1',
    receiptNo: 'PZ/SZC1/2026/11/0041',
    receivedAt: at('2026-11-10', '12:00'),
    supplierName: 'Chemia-Prod sp. z o.o.',
    expiresAt: '2030-11-30',
    location: 'D-01-3',
    received: 1441,
    onHand: 1081,
    unitCost: '4.50',
    movements: [
      {
        at: at('2026-11-16', '08:15'),
        documentNo: 'WZ/SZC1/2026/11/0311',
        documentType: 'WZ',
        target: 'ZAM/2026/11/0142 · Hurtownia Bracia Nowak',
        targetShort: 'Bracia Nowak',
        orderNo: 'ZAM/2026/11/0142',
        buyerName: 'Hurtownia Bracia Nowak',
        quantity: -360,
      },
    ],
  }),
  seedBatch({
    batchNo: 'C-2609-31',
    productName: CHEMPOL,
    gtin: '5907771234561',
    warehouseCode: 'WAW1',
    receiptNo: 'PZ/WAW1/2026/09/0012',
    receivedAt: at('2026-09-30', '10:00'),
    supplierName: 'Chemia-Prod sp. z o.o.',
    expiresAt: '2027-09-30',
    location: 'B-02-4',
    received: 60,
    onHand: 60,
    unitCost: '39.00',
  }),
  seedBatch({
    batchNo: 'K-2611-05',
    productName: KARTON,
    gtin: '5901234890011',
    warehouseCode: 'WAW1',
    receiptNo: 'PZ/WAW1/2026/11/0019',
    receivedAt: at('2026-11-05', '08:40'),
    supplierName: 'Karton-Pak S.A.',
    expiresAt: '2031-11-30',
    location: 'E-04-1',
    received: 380,
    onHand: 380,
    unitCost: '6.30',
  }),
];

export const batchFixtures = createFixtureCollection<Batch>(() => INITIAL_BATCHES);

const toMoney = (value: number) => (Math.round(value * 100) / 100).toFixed(2);

export interface ReceiveBatchInput {
  batchNo: string;
  productName: string;
  gtin?: string;
  warehouseCode: string;
  /** Posted PZ number. */
  receiptNo: string;
  /** ISO instant; defaults to now. */
  receivedAt?: string;
  supplierName: string;
  expiresAt: string | null;
  quantity: number;
  /** Unit cost incl. allocated additional costs — decimal string. */
  unitCost: string;
  location?: string;
}

/**
 * PF-05 fixture side effect of posting a PZ line: creates the batch (SCR-303 / SCR-304) and raises the
 * stock row of the product × warehouse (SCR-302), creating the row when the product is new there.
 * Synchronous store write — call it inside the document mutation, then invalidate
 * `queryKeys.warehouse.batches` and `queryKeys.warehouse.stock`.
 */
export function receiveBatchFixture(input: ReceiveBatchInput): Batch {
  const receivedAt = input.receivedAt ?? new Date().toISOString();
  const location = input.location ?? 'PRZYJĘCIA';
  const created = batchFixtures.upsert(
    seedBatch({
      batchNo: input.batchNo,
      productName: input.productName,
      gtin: input.gtin ?? '',
      warehouseCode: input.warehouseCode,
      receiptNo: input.receiptNo,
      receivedAt,
      supplierName: input.supplierName,
      expiresAt: input.expiresAt,
      location,
      received: input.quantity,
      onHand: input.quantity,
      unitCost: input.unitCost,
    }),
    b => b.id
  );
  const stockBatch = {
    batchNo: input.batchNo,
    expiresAt: input.expiresAt ?? '',
    location,
    onHand: input.quantity,
    blocked: 0,
  };
  const addedValue = input.quantity * Number(input.unitCost);
  const existing = stockFixtures.update(
    s => s.productName === input.productName && s.warehouseCode === input.warehouseCode,
    s => ({
      ...s,
      onHand: s.onHand + input.quantity,
      value: toMoney(Number(s.value) + addedValue),
      batches: [...s.batches.filter(b => b.batchNo !== input.batchNo), stockBatch],
    })
  );
  if (!existing) {
    stockFixtures.set([
      ...stockFixtures.all(),
      {
        id: `stk-${input.batchNo.toLowerCase()}-${input.warehouseCode.toLowerCase()}`,
        productName: input.productName,
        gtin: input.gtin ?? '',
        warehouseCode: input.warehouseCode,
        onHand: input.quantity,
        reserved: 0,
        blocked: 0,
        inTransit: null,
        reorderPoint: 0,
        notify: ['WSV'],
        value: toMoney(addedValue),
        batches: [stockBatch],
      },
    ]);
  }
  return created;
}

// ---------------------------------------------------------------- queries

export function useBatchesQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.batches(tenant), fixtureScenario()],
    queryFn: async (): Promise<Batch[]> => {
      if (!fixturesEnabled()) return http<Batch[]>('/api/v1/inventory/batches'); // TODO(api)
      return fixtureResponse(() => (fixtureScenario() === 'empty' ? [] : batchFixtures.all()));
    },
  });
}

/** One batch with its movements; `null` when the number is unknown (SCR-304 not-found frame). */
export function useBatchQuery(batchId: string) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.batches(tenant), 'detail', batchId],
    queryFn: async (): Promise<Batch | null> => {
      if (!fixturesEnabled()) {
        return http<Batch>(`/api/v1/inventory/batches/${encodeURIComponent(batchId)}`); // TODO(api)
      }
      return fixtureResponse(() => batchFixtures.find(b => b.id === batchId) ?? null);
    },
  });
}

export interface BlockBatchInput {
  id: string;
  quantity: number;
  reason: string;
  note?: string;
}

/** DLG-303: blocked quantity is excluded from reservations; the stock row's „Zablokowane” follows. */
export function useBlockBatchMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, quantity, reason, note }: BlockBatchInput) => {
      if (!fixturesEnabled()) {
        return http(`/api/v1/inventory/batches/${encodeURIComponent(id)}/block`, {
          method: 'POST',
          body: { quantity, reason, note },
        }); // TODO(api)
      }
      return fixtureResponse(() => {
        const current = batchFixtures.find(b => b.id === id);
        if (!current)
          throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Batch not found' });
        if (current.status === 'CONSUMED' || current.onHand === 0) {
          throw new ApiError({
            status: 409,
            code: 'BATCH_ALREADY_CONSUMED',
            detail: 'Batch already consumed',
          });
        }
        const blocked = Math.min(current.onHand, quantity);
        const delta = blocked - current.blocked;
        const updated = batchFixtures.update(
          b => b.id === id,
          b => ({
            ...b,
            blocked,
            blockReason: note ? `${reason} — ${note}` : reason,
            status: blocked >= b.onHand ? 'BLOCKED' : b.status,
          })
        );
        stockFixtures.update(
          s => s.batches.some(b => b.batchNo === current.batchNo),
          s => ({
            ...s,
            blocked: Math.max(0, s.blocked + delta),
            batches: s.batches.map(b => (b.batchNo === current.batchNo ? { ...b, blocked } : b)),
          })
        );
        return updated;
      });
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.batches(tenant) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
      ]);
    },
  });
}

// ---------------------------------------------------------------- DLG-304 recall (BL-50)

export interface RecallBatchInput {
  id: string;
  reason: string;
  note?: string;
}

/** An order on the forward trace of the recalled stock (WZ issued and/or still reserved). */
export interface RecallAffectedOrder {
  orderId: string;
  orderNo?: string;
  buyerCompanyId?: string;
  buyerName?: string;
  issuedQty: number;
  reservedQty: number;
}

/** `POST /api/v1/inventory/batches/{id}/recall` — the batch and its MM descendants become RECALLED. */
export interface BatchRecallResult {
  batchId: string;
  batchNo: string;
  offerId: string;
  status: BatchStatus;
  reason: string;
  recalledAt: string;
  recalledBatches: {
    batchId: string;
    batchNo: string;
    warehouseCode: string;
    onHand: number;
    reserved: number;
    blocked: number;
  }[];
  affectedOrders: RecallAffectedOrder[];
  affectedBuyerCompanyIds: string[];
}

/**
 * DLG-304 „Wycofaj i powiadom”: recall (vault 34 §8). The server blocks every unit that is not reserved (also in the
 * warehouses the batch moved to) and emits `BatchRecalled` → notification to the seller and the affected buyers.
 */
export function useRecallBatchMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, reason, note }: RecallBatchInput): Promise<BatchRecallResult> => {
      if (!fixturesEnabled()) {
        return http<BatchRecallResult>(
          `/api/v1/inventory/batches/${encodeURIComponent(id)}/recall`,
          {
            method: 'POST',
            body: { reason, note },
          }
        );
      }
      return fixtureResponse(() => {
        const current = batchFixtures.find(b => b.id === id);
        if (!current)
          throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Batch not found' });
        if (current.status === 'RECALLED') {
          throw new ApiError({
            status: 409,
            code: 'BATCH_ALREADY_RECALLED',
            detail: 'Batch already recalled',
          });
        }
        const recalledAt = new Date().toISOString();
        const text = note ? `${reason} — ${note}` : reason;
        batchFixtures.update(
          b => b.id === id,
          b => ({
            ...b,
            blocked: b.onHand,
            blockReason: text,
            status: 'RECALLED',
            recalledAt,
            recallReason: text,
          })
        );
        stockFixtures.update(
          s => s.batches.some(b => b.batchNo === current.batchNo),
          s => ({
            ...s,
            blocked: s.blocked + (current.onHand - current.blocked),
            batches: s.batches.map(b =>
              b.batchNo === current.batchNo ? { ...b, blocked: current.onHand } : b
            ),
          })
        );
        const issued = current.movements.filter(m => m.documentType === 'WZ' && m.quantity < 0);
        return {
          batchId: current.id,
          batchNo: current.batchNo,
          offerId: '',
          status: 'RECALLED' as const,
          reason: text,
          recalledAt,
          recalledBatches: [
            {
              batchId: current.id,
              batchNo: current.batchNo,
              warehouseCode: current.warehouseCode,
              onHand: current.onHand,
              reserved: 0,
              blocked: current.onHand,
            },
          ],
          affectedOrders: issued.map(m => ({
            orderId: m.orderNo ?? m.id,
            orderNo: m.orderNo,
            buyerName: m.buyerName,
            issuedQty: -m.quantity,
            reservedQty: 0,
          })),
          affectedBuyerCompanyIds: [
            ...new Set(issued.flatMap(m => (m.buyerName ? [m.buyerName] : []))),
          ],
        };
      });
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.batches(tenant) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
      ]);
    },
  });
}
