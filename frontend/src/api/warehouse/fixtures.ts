import { onFixtureEvents, type FixtureOrderLine } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';

import type {
  BatchOption,
  DockBooking,
  FulfillmentOrder,
  FulfillmentStatus,
  HandlingUnit,
  LoadingDay,
  LoadingUnit,
  PickLine,
  StockBatch,
  StockLevel,
  TransferOrder,
} from './types';

// TODO(api): inter-warehouse transfers (MM) have no endpoint yet. Moved from routes/supplier/inventory.transfers.tsx.
export const INITIAL_TRANSFERS: TransferOrder[] = [
  {
    id: 'trf-01',
    transferNo: 'TRF-2026-0812',
    sourceHub: 'Central DC Warszawa (WH-WAW-01)',
    destinationHub: 'Silesia Logistics Hub Katowice (WH-KTW-03)',
    sku: 'SKU-PAL-01',
    productName: 'EPAL Euro-Pallet Standard',
    quantity: 300,
    carrier: 'Nexlify Inter-DC Shuttle #4',
    status: 'IN_TRANSIT',
    initiatedBy: 'A. Kowalska',
    createdAt: '2026-10-06',
    eta: 'TODAY',
    etaTime: '17:30',
  },
  {
    id: 'trf-02',
    transferNo: 'TRF-2026-0813',
    sourceHub: 'Central DC Warszawa (WH-WAW-01)',
    destinationHub: 'Port Logistics Hub Szczecin (WH-SZC-02)',
    sku: 'SKU-STR-05',
    productName: 'Industrial Stretch Film 23mic',
    quantity: 120,
    carrier: 'Baltic Shuttle Line',
    status: 'RECEIVED',
    initiatedBy: 'M. Nowak',
    createdAt: '2026-10-03',
    eta: 'DELIVERED',
    etaTime: '',
  },
];

// ================================================================ Figma demo data (page 1:8 03 Magazyn)
// TODO(api): stock levels, the fulfilment queue, picking and dock slots have no endpoints yet.

const WARSAW = 'Europe/Warsaw';

/** Minutes Warsaw is ahead of UTC at `date`. */
function warsawOffsetMinutes(date: Date): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: WARSAW,
    hourCycle: 'h23',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).formatToParts(date);
  const get = (type: string) => Number(parts.find(p => p.type === type)?.value ?? 0);
  const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'));
  return Math.round((asUtc - date.getTime()) / 60000);
}

/** ISO instant of `hour:minute` Warsaw time, `dayOffset` calendar days from today (Warsaw). */
export function warsawAt(dayOffset: number, hour: number, minute = 0, now = new Date()): string {
  const [y, m, d] = new Intl.DateTimeFormat('en-CA', {
    timeZone: WARSAW,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  })
    .format(now)
    .split('-')
    .map(Number);
  const guess = Date.UTC(y!, m! - 1, d! + dayOffset, hour, minute);
  return new Date(guess - warsawOffsetMinutes(new Date(guess)) * 60000).toISOString();
}

/** Calendar-day offset of the `n`-th working day from today (Mon–Fri). */
function workingDayOffset(n: number, now = new Date()): number {
  const weekday = new Date(warsawAt(0, 12, 0, now)).getUTCDay();
  let offset = 0;
  let left = n;
  let day = weekday;
  while (left > 0) {
    offset += 1;
    day = (day + 1) % 7;
    if (day !== 0 && day !== 6) left -= 1;
  }
  return offset;
}

// ---------------------------------------------------------------- SCR-302

const batch = (
  batchNo: string,
  expiresAt: string,
  location: string,
  onHand: number,
  blocked = 0
): StockBatch => ({
  batchNo,
  expiresAt,
  location,
  onHand,
  blocked,
});

const INITIAL_STOCK: StockLevel[] = [
  {
    id: 'stk-folia-szc1',
    productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    gtin: '5901234123457',
    warehouseCode: 'SZC1',
    onHand: 412,
    reserved: 186,
    blocked: 0,
    inTransit: null,
    reorderPoint: 80,
    notify: ['WSV'],
    value: '9476.00',
    batches: [
      batch('F-2611-07', '2028-11-30', 'A-03-2', 400),
      batch('F-2610-02', '2028-10-31', 'A-03-1', 12),
    ],
  },
  {
    id: 'stk-chempol-waw1',
    productName: 'Środek czyszczący ChemPol Pro 5 l',
    gtin: '5907771234561',
    warehouseCode: 'WAW1',
    onHand: 60,
    reserved: 24,
    blocked: 0,
    inTransit: 120,
    reorderPoint: 50,
    notify: ['WSV', 'SAL'],
    value: '2340.00',
    batches: [batch('C-2609-31', '2027-09-30', 'B-02-4', 60)],
  },
  {
    id: 'stk-chempol-szc1',
    productName: 'Środek czyszczący ChemPol Pro 5 l',
    gtin: '5907771234561',
    warehouseCode: 'SZC1',
    onHand: 520,
    reserved: 144,
    blocked: 12,
    inTransit: null,
    reorderPoint: 100,
    notify: ['WSV'],
    value: '20280.00',
    batches: [
      batch('C-2610-22', '2027-10-31', 'C-11-1', 96),
      batch('C-2611-03', '2027-11-30', 'C-11-2', 412),
      batch('C-2609-14', '2027-09-30', 'C-12-1', 12, 12),
    ],
  },
  {
    id: 'stk-tasma-szc1',
    productName: 'Taśma pakowa 48 mm × 66 m, brązowa',
    gtin: '5901234567012',
    warehouseCode: 'SZC1',
    onHand: 1081,
    reserved: 360,
    blocked: 0,
    inTransit: null,
    reorderPoint: 200,
    notify: ['WSV'],
    value: '4864.50',
    batches: [batch('T-2611-01', '2030-11-30', 'D-01-3', 1081)],
  },
  {
    id: 'stk-karton-waw1',
    productName: 'Karton klapowy 600×400×400 mm, 5-warstwowy',
    gtin: '5901234890011',
    warehouseCode: 'WAW1',
    onHand: 380,
    reserved: 0,
    blocked: 0,
    inTransit: 400,
    reorderPoint: 150,
    notify: ['WSV'],
    value: '2394.00',
    batches: [batch('K-2611-05', '2031-11-30', 'E-04-1', 380)],
  },
];

export const stockFixtures = createFixtureCollection<StockLevel>(() => INITIAL_STOCK);

// ---------------------------------------------------------------- SCR-316 / SCR-317

const FOLIA_BATCHES: BatchOption[] = [
  { batchNo: 'F-2611-07', expiresAt: '2028-11-30', location: 'A-03-2', available: 400 },
  { batchNo: 'F-2612-01', expiresAt: '2028-12-31', location: 'A-04-1', available: 220 },
];
const CHEMPOL_BATCHES: BatchOption[] = [
  { batchNo: 'C-2610-22', expiresAt: '2027-10-31', location: 'C-11-1', available: 96 },
  { batchNo: 'C-2611-03', expiresAt: '2027-11-30', location: 'C-11-2', available: 148 },
  {
    batchNo: 'C-2609-14',
    expiresAt: '2027-09-30',
    location: 'C-12-1',
    available: 12,
    blockedReason: 'zablokowana · reklamacja',
  },
];

function line(
  id: string,
  productName: string,
  shortName: string,
  options: BatchOption[],
  batchIndex: number,
  quantity: number,
  weightKgPerUnit: number,
  picked = 0
): PickLine {
  const chosen = options[batchIndex]!;
  return {
    id,
    productName,
    shortName,
    batchNo: chosen.batchNo,
    batchExpiresAt: chosen.expiresAt,
    location: chosen.location,
    quantity,
    picked,
    status: picked === 0 ? 'PENDING' : picked >= quantity ? 'PICKED' : 'PARTIAL',
    fefo: true,
    weightKgPerUnit,
    batchOptions: options,
  };
}

interface OrderSeed {
  no: string;
  buyer: string;
  workingDay: number;
  window: [number, number];
  status: FulfillmentStatus;
  weightKg: number;
  lines: PickLine[];
  units?: HandlingUnit[];
  wz: string;
}

const genericLines = (no: string, count: number, qty: number): PickLine[] =>
  Array.from({ length: count }, (_, i) =>
    line(
      `${no}-l${i + 1}`,
      i % 2 ? 'Taśma pakowa 48 mm × 66 m, brązowa' : 'Karton klapowy 600×400×400 mm',
      i % 2 ? 'Taśma pakowa' : 'Karton klapowy',
      [
        {
          batchNo: i % 2 ? 'T-2611-01' : 'K-2611-05',
          expiresAt: '2030-11-30',
          location: i % 2 ? 'D-01-3' : 'E-04-1',
          available: 1000,
        },
      ],
      0,
      qty,
      0.6
    )
  );

function orderSeeds(): OrderSeed[] {
  return [
    {
      no: 'ZAM/2026/11/0142',
      buyer: 'Hurtownia Bracia Nowak',
      workingDay: 1,
      window: [12, 16],
      status: 'PAID',
      weightKg: 486,
      lines: [
        line(
          '0142-l1',
          'Folia stretch 23 µm, 500 mm, 2,4 kg',
          'Folia stretch',
          FOLIA_BATCHES,
          0,
          400,
          0.655
        ),
        line(
          '0142-l2',
          'Środek czyszczący ChemPol Pro 5 l',
          'ChemPol Pro 5 l',
          CHEMPOL_BATCHES,
          0,
          72,
          1.0
        ),
        line(
          '0142-l3',
          'Środek czyszczący ChemPol Pro 5 l',
          'ChemPol Pro 5 l',
          CHEMPOL_BATCHES,
          1,
          48,
          1.0
        ),
      ],
      wz: 'WZ/SZC1/2026/11/0311',
    },
    {
      no: 'ZAM/2026/11/0139',
      buyer: 'Delikatesy Centrum Łódź',
      workingDay: 1,
      window: [8, 12],
      status: 'PAID',
      weightKg: 212,
      lines: genericLines('0139', 4, 24),
      wz: 'WZ/SZC1/2026/11/0312',
    },
    {
      no: 'ZAM/2026/11/0137',
      buyer: 'Hotel Radisson Szczecin',
      workingDay: 2,
      window: [8, 12],
      status: 'IN_PROCESSING',
      weightKg: 318,
      lines: [
        line(
          '0137-l1',
          'Środek czyszczący ChemPol Pro 5 l',
          'ChemPol Pro 5 l',
          CHEMPOL_BATCHES,
          1,
          60,
          1.0,
          30
        ),
      ],
      wz: 'WZ/SZC1/2026/11/0313',
    },
    {
      no: 'ZAM/2026/11/0133',
      buyer: 'Elektro-Hurt Kraków',
      workingDay: 2,
      window: [12, 16],
      status: 'PAID',
      weightKg: 144,
      lines: genericLines('0133', 3, 80),
      wz: 'WZ/SZC1/2026/11/0314',
    },
    {
      no: 'ZAM/2026/11/0130',
      buyer: 'Szpital Wojewódzki Szczecin',
      workingDay: 3,
      window: [8, 12],
      status: 'PAID',
      weightKg: 1020,
      lines: genericLines('0130', 6, 200),
      wz: 'WZ/SZC1/2026/11/0315',
    },
    ...[
      ['ZAM/2026/11/0128', 'Biuro Rachunkowe Fides', 86],
      ['ZAM/2026/11/0126', 'Piekarnia Złoty Kłos', 140],
      ['ZAM/2026/11/0124', 'Hurtownia Bracia Nowak', 512],
      ['ZAM/2026/11/0121', 'Apteka Pod Lipami', 64],
      ['ZAM/2026/11/0119', 'Hotel Radisson Szczecin', 233],
      ['ZAM/2026/11/0117', 'Elektro-Hurt Kraków', 402],
      ['ZAM/2026/11/0115', 'Delikatesy Centrum Łódź', 118],
    ].map(([no, buyer, weightKg], i): OrderSeed => {
      const lines = genericLines(String(no).slice(-4), 2, 40).map(l => ({
        ...l,
        picked: l.quantity,
        status: 'PICKED' as const,
      }));
      return {
        no: String(no),
        buyer: String(buyer),
        workingDay: 1,
        window: i % 2 ? [12, 16] : [8, 12],
        status: 'READY_FOR_PLANNING',
        weightKg: Number(weightKg),
        lines,
        units: [
          {
            sscc: `00590123400000041${String(i).padStart(2, '0')}`,
            type: 'EUR_PALLET',
            contents: 'Karton klapowy × 40',
            weightKg: Number(weightKg),
          },
        ],
        wz: `WZ/SZC1/2026/11/03${String(i).padStart(2, '0')}`,
      };
    }),
  ];
}

function buildOrders(): FulfillmentOrder[] {
  return orderSeeds().map(seed => {
    const day = workingDayOffset(seed.workingDay);
    const cutoffDay = workingDayOffset(seed.workingDay - 1);
    return {
      id: seed.no,
      orderNumber: seed.no,
      buyerName: seed.buyer,
      warehouseCode: 'SZC1',
      deliveryStart: warsawAt(day, seed.window[0]),
      deliveryEnd: warsawAt(day, seed.window[1]),
      cutoffAt: warsawAt(cutoffDay, 14),
      status: seed.status,
      weightKg: seed.weightKg,
      lines: seed.lines,
      units: seed.units ?? [],
      wzNumber: seed.wz,
      wzStatus: 'DRAFT',
    };
  });
}

export const fulfillmentFixtures = createFixtureCollection<FulfillmentOrder>(buildOrders);

// ---------------------------------------------------------------- OrderPaid → SCR-316 (api/fixture-bridge)

/** The warehouse SZC1 belongs to the demo seller ChemPol S.A. (Sprzedaż / Magazyn personas). */
const WAREHOUSE_SELLER_ID = 'seller-chempol';
export const WAREHOUSE_SELLER_NAME = 'ChemPol S.A.';

const PRODUCT_BATCHES: Record<string, { shortName: string; options: BatchOption[] }> = {
  'folia-stretch-23': { shortName: 'Folia stretch', options: FOLIA_BATCHES },
  'srodek-chempol-pro-5l': { shortName: 'ChemPol Pro 5 l', options: CHEMPOL_BATCHES },
};

/** FEFO split of an order line over the product's batches (the seed order 0142 has the same shape). */
function pickLinesFor(orderNo: string, orderLine: FixtureOrderLine, first: number): PickLine[] {
  const known = PRODUCT_BATCHES[orderLine.masterProductId];
  const options: BatchOption[] = known?.options ?? [
    { batchNo: 'B-2611-01', expiresAt: '2030-11-30', location: 'D-02-1', available: 100_000 },
  ];
  const shortName = known?.shortName ?? orderLine.productName.split(' ').slice(0, 2).join(' ');
  const fefo = options
    .map((option, index) => ({ option, index }))
    .filter(({ option }) => !option.blockedReason)
    .sort((a, b) => a.option.expiresAt.localeCompare(b.option.expiresAt));
  const lines: PickLine[] = [];
  let rest = orderLine.quantity;
  fefo.forEach(({ option, index }, k) => {
    const quantity = k === fefo.length - 1 ? rest : Math.min(rest, option.available);
    if (quantity <= 0) return;
    lines.push(
      line(
        `${orderNo.slice(-4)}-l${first + lines.length}`,
        orderLine.productName,
        shortName,
        options,
        index,
        quantity,
        orderLine.weightKg
      )
    );
    rest -= quantity;
  });
  return lines;
}

/** Cut-off for D+1 planning: 14:00 the day before the delivery window. */
function cutoffBefore(start: string): string {
  const d = new Date(start);
  d.setDate(d.getDate() - 1);
  d.setHours(14, 0, 0, 0);
  return d.toISOString();
}

onFixtureEvents({
  // A real purchase order replaces the Figma seed row with the same number (seed ZAM/2026/11/0142).
  'order.placed': e => {
    if (e.sellerId !== WAREHOUSE_SELLER_ID) return;
    fulfillmentFixtures.set(
      fulfillmentFixtures.all().filter(o => o.orderNumber !== e.orderNumber || Boolean(o.purchaseOrder))
    );
  },
  // OrderPaid: the buyer's lines enter "Do kompletacji".
  'order.paid': e => {
    if (e.sellerId !== WAREHOUSE_SELLER_ID) return;
    if (fulfillmentFixtures.find(o => o.orderNumber === e.orderNumber && o.purchaseOrder === true)) return;
    const lines = e.lines.reduce<PickLine[]>(
      (all, orderLine) => [...all, ...pickLinesFor(e.orderNumber, orderLine, all.length + 1)],
      []
    );
    const others = fulfillmentFixtures.all().filter(o => o.orderNumber !== e.orderNumber);
    fulfillmentFixtures.set([
      {
        id: e.orderNumber,
        orderNumber: e.orderNumber,
        buyerName: e.buyerName,
        warehouseCode: 'SZC1',
        deliveryStart: e.window.start,
        deliveryEnd: e.window.end,
        cutoffAt: cutoffBefore(e.window.start),
        status: 'PAID',
        weightKg: Math.round(lines.reduce((sum, l) => sum + l.quantity * l.weightKgPerUnit, 0)),
        lines,
        units: [],
        wzNumber: `WZ/SZC1/2026/11/${String(169 + Number(e.orderNumber.slice(-4))).padStart(4, '0')}`,
        wzStatus: 'DRAFT',
        purchaseOrder: true,
        deliveryCity: e.deliveryCity,
      },
      ...others,
    ]);
  },
});

// ---------------------------------------------------------------- SCR-318 / SCR-319

const unit = (
  n: number,
  stop: number,
  weightKg: number,
  scanned: boolean,
  sscc: string
): LoadingUnit => ({
  sscc,
  label: `Paleta ${n}`,
  stop,
  weightKg,
  scanned,
});

/** SEMI 3 × 11 places from the cab, laid out as the Figma frame SCR-319 (one place still empty, one wrong-order pallet). */
function semiPlan(): DockBooking['plan'] {
  const cols = [1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4];
  const rows = [0, 1, 2].map(row =>
    cols.map((stop, col): { stop: number; wrongOrder?: boolean } | null =>
      row === 0 && col === 10 ? null : { stop }
    )
  );
  rows[2]![1] = { stop: 1, wrongOrder: true };
  return rows.flat();
}

function buildLoadingDay(): LoadingDay {
  const at = (h: number, m = 0) => warsawAt(0, h, m);
  return {
    warehouseCode: 'SZC1',
    date: at(12),
    planNo: '1188',
    confirmBy: at(18),
    docks: [1, 2, 3, 4].map(n => ({ id: `dock-${n}`, label: `Rampa ${n}` })),
    bookings: [
      {
        id: 'TR-0412',
        dockId: 'dock-1',
        start: at(7),
        end: at(7, 45),
        documentNo: 'DST/0087',
        status: 'IN_LOADING',
        tripNo: 'TR-0412',
        vehicle: { plate: 'ZS 4521K', type: 'SEMI' },
        driverName: 'Tomasz Mazur',
        unitCount: 4,
        sealNo: 'PL-2026-118842',
        units: [
          unit(1, 3, 248, true, '00590771200000042127'),
          unit(2, 3, 238, true, '00590771200000099990'),
          unit(3, 2, 205, false, '00590771200000042141'),
          unit(4, 1, 190, false, '00590771200000042158'),
        ],
        foreignScans: [{ sscc: '00590771200000042134', code: 'HU_UNKNOWN' }],
        plan: semiPlan(),
        documents: [
          {
            number: 'WZ/SZC1/2026/11/0311',
            kind: 'WZ',
            caption: 'ZAM/2026/11/0142',
            status: 'READY',
          },
          { number: 'CMR/2026/11/0412', kind: 'CMR', caption: '', status: 'TO_SIGN' },
          { number: 'LP/2026/11/0087', kind: 'PACKING_LIST', caption: '', status: 'READY' },
        ],
      },
      {
        id: 'TR-0413',
        dockId: 'dock-1',
        start: at(9, 30),
        end: at(10, 0),
        documentNo: 'DST/0091',
        status: 'CONFIRMED',
        tripNo: 'TR-0413',
        vehicle: { plate: 'WGM 2210P', type: 'TRUCK' },
        driverName: 'Krzysztof Lis',
        unitCount: 3,
        units: [
          unit(1, 2, 210, false, '00590771200000043018'),
          unit(2, 2, 196, false, '00590771200000043025'),
          unit(3, 1, 240, false, '00590771200000043032'),
        ],
        plan: [
          { stop: 2 },
          { stop: 2 },
          { stop: 1 },
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
        ],
        documents: [
          {
            number: 'WZ/SZC1/2026/11/0316',
            kind: 'WZ',
            caption: 'ZAM/2026/11/0128',
            status: 'READY',
          },
          { number: 'CMR/2026/11/0413', kind: 'CMR', caption: '', status: 'TO_SIGN' },
        ],
      },
      {
        id: 'TR-0414',
        dockId: 'dock-2',
        start: at(11),
        end: at(11, 30),
        documentNo: 'DST/0093',
        status: 'PROPOSED',
        tripNo: 'TR-0414',
        vehicle: { plate: 'PO 7731C', type: 'TRUCK' },
        driverName: 'Adam Nowicki',
        unitCount: 2,
        units: [
          unit(1, 1, 262, false, '00590771200000044015'),
          unit(2, 1, 224, false, '00590771200000044022'),
        ],
        plan: [
          { stop: 1 },
          { stop: 1 },
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
        ],
        documents: [
          {
            number: 'WZ/SZC1/2026/11/0317',
            kind: 'WZ',
            caption: 'ZAM/2026/11/0126',
            status: 'READY',
          },
          { number: 'CMR/2026/11/0414', kind: 'CMR', caption: '', status: 'TO_SIGN' },
        ],
      },
      {
        id: 'TR-0415',
        dockId: 'dock-4',
        start: at(15),
        end: at(15, 30),
        documentNo: 'DST/0101',
        status: 'PROPOSED',
        tripNo: 'TR-0415',
        vehicle: { plate: 'KR 9902A', type: 'VAN' },
        driverName: 'Ewa Duda',
        unitCount: 1,
        units: [unit(1, 1, 118, false, '00590771200000045012')],
        plan: [{ stop: 1 }, null, null, null, null, null],
        documents: [
          {
            number: 'WZ/SZC1/2026/11/0318',
            kind: 'WZ',
            caption: 'ZAM/2026/11/0115',
            status: 'READY',
          },
        ],
      },
      {
        id: 'bk-wz-0188',
        dockId: 'dock-1',
        start: at(6),
        end: at(6, 45),
        documentNo: 'WZ/0188',
        status: 'LOADED',
      },
      {
        id: 'bk-dst-0079',
        dockId: 'dock-2',
        start: at(7),
        end: at(7, 30),
        documentNo: 'DST/0079',
        status: 'SHORT_LOADED',
      },
      {
        id: 'bk-pz-0031',
        dockId: 'dock-2',
        start: at(13),
        end: at(14),
        documentNo: 'PZ/0031',
        status: 'CONFIRMED',
      },
      {
        id: 'bk-anul',
        dockId: 'dock-3',
        start: at(6, 30),
        end: at(7),
        documentNo: 'DST/0084',
        status: 'CANCELLED',
      },
      {
        id: 'bk-dst-0095',
        dockId: 'dock-3',
        start: at(10),
        end: at(11, 30),
        documentNo: 'DST/0095',
        status: 'CONFIRMED',
      },
      {
        id: 'bk-pz-0033',
        dockId: 'dock-4',
        start: at(8),
        end: at(9, 30),
        documentNo: 'PZ/0033',
        status: 'IN_LOADING',
      },
    ],
  };
}

export const loadingDayFixtures = createFixtureCollection<LoadingDay>(() => [buildLoadingDay()]);
