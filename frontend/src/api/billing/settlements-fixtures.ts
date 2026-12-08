import { createFixtureCollection } from '@/api/fixture-store';

import { directInvoiceFixtures } from './direct-invoices-fixtures';
import { fromGrosze, toGrosze } from './invoice-money';
import type {
  AgingBucket,
  AgingView,
  AllocationView,
  AuditEntryView,
  CashRegisterView,
  CashReportView,
  CounterpartyBalanceRow,
  CounterpartyCard,
  ExceptionRow,
  OpenItemView,
  PaymentSummary,
  PaymentView,
  PurchaseInvoiceSummary,
  PurchaseInvoiceView,
  SettlementSide,
} from './settlements-types';

// Fixture mode only (dev, `VITE_FIXTURES=true`): in-memory cash desk, journal and rozrachunki with the shapes of the
// billing DTOs. The numbers are those of the stand seed (spec §10): cash register K1 (opening 2 000,00), PB/2026/00001
// 1 000,00 on the advance invoice FZ/2026/12/0001, KP 800,00 without allocation, KW 150,00, RK/K1/2026/001 closing
// 2 650,00, supplier invoice DR/11/2026/118 of 4 920,00 paid 1 000,00 by PB/2026/00002. Added for the screens: a second
// register, one overdue sales invoice of Sklep Nadmorski and the unpaid advance of Elektro-Hurt (from the WS-3 fixtures).

export const FIXTURE_USER = 'anna.kowalska@agro-pol.example';
/** Today in Europe/Warsaw (the backend's business date), `YYYY-MM-DD`. */
export const todayIso = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());

/** Whole days from `from` to `to` (ISO dates). */
export const daysBetween = (from: string, to: string) =>
  Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);

export const bucketOf = (daysOverdue: number | null): AgingBucket | null => {
  if (daysOverdue === null) return null;
  if (daysOverdue <= 0) return 'NOT_DUE';
  if (daysOverdue <= 30) return 'D1_30';
  if (daysOverdue <= 60) return 'D31_60';
  if (daysOverdue <= 90) return 'D61_90';
  return 'D90_PLUS';
};

export const FIXTURE_COUNTERPARTIES: CounterpartyCard[] = [
  { id: 'cp-polnoc', name: 'Hurtownia Północ Sp. z o.o.', nip: '5842751079', street: 'ul. Portowa 12', postalCode: '80-001', city: 'Gdańsk', country: 'PL' },
  { id: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.', nip: '5811004433', street: 'ul. Morska 3', postalCode: '81-001', city: 'Gdynia', country: 'PL' },
  { id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', nip: '7010012345', street: 'ul. Polna 8', postalCode: '05-800', city: 'Pruszków', country: 'PL' },
  { id: 'cp-elektro', name: 'Elektro-Hurt Kraków S.A.', nip: '6770065406', street: 'ul. Długa 7', postalCode: '31-147', city: 'Kraków', country: 'PL' },
];
const cardOf = (id: string | null | undefined) => FIXTURE_COUNTERPARTIES.find(c => c.id === id);

export const cashRegisterFixtures = createFixtureCollection<CashRegisterView>(() => [
  {
    id: 'reg-k1', code: 'K1', name: 'Kasa główna', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01',
    openingBalance: '2000.00', balance: '2650.00', openFrom: '2026-12-03',
    lastReport: { id: 'rk-1', number: 'RK/K1/2026/001', periodFrom: '2026-12-01', periodTo: '2026-12-02', closingBalance: '2650.00', status: 'CLOSED' },
    today: { in: '0.00', out: '0.00' }, documentCount: 2,
    actions: { canOperate: true, canEdit: false, canArchive: false, canCloseReport: false }, note: 'Kasa przy wejściu do biura',
  },
  {
    id: 'reg-k2', code: 'K2', name: 'Kasa sklepowa', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01',
    openingBalance: '500.00', balance: '500.00', openFrom: '2026-12-01', lastReport: null,
    today: { in: '0.00', out: '0.00' }, documentCount: 0,
    actions: { canOperate: true, canEdit: true, canArchive: false, canCloseReport: false }, note: null,
  },
]);

export const cashReportFixtures = createFixtureCollection<CashReportView>(() => [
  {
    id: 'rk-1', number: 'RK/K1/2026/001', registerId: 'reg-k1', registerCode: 'K1', registerName: 'Kasa główna',
    periodFrom: '2026-12-01', periodTo: '2026-12-02', openingBalance: '2000.00', totalIn: '800.00', totalOut: '150.00',
    closingBalance: '2650.00', documentCount: 2, status: 'CLOSED', closedAt: '2026-12-03T07:30:00Z', closedByEmail: FIXTURE_USER,
    reopenedAt: null, reopenedByEmail: null, reopenReason: null, actions: { canReopen: true },
    lines: [
      { paymentId: 'pay-kp-1', date: '2026-12-02', number: 'KP/K1/2026/0001', docType: 'KP', party: 'Sklep Nadmorski s.c.', description: 'Wpłata gotówką', in: '800.00', out: null, balanceAfter: '2800.00', cancelled: false },
      { paymentId: 'pay-kw-1', date: '2026-12-02', number: 'KW/K1/2026/0001', docType: 'KW', party: null, description: 'Materiały biurowe', in: null, out: '150.00', balanceAfter: '2650.00', cancelled: false },
    ],
  },
]);

const allocation = (a: Partial<AllocationView> & Pick<AllocationView, 'id' | 'paymentId' | 'paymentNumber' | 'targetType' | 'targetId' | 'targetNumber' | 'amount'>): AllocationView => ({
  paymentDate: '2026-12-02', paymentMethod: 'BANK_TRANSFER', status: 'LIVE', origin: 'USER', createdAt: '2026-12-02T09:00:00Z',
  createdByEmail: FIXTURE_USER, releasedAt: null, releasedByEmail: null, releaseReason: null, actions: { canRelease: true },
  targetKind: null, targetFaKind: null, ...a,
});

export const paymentFixtures = createFixtureCollection<PaymentView>(() => [
  {
    id: 'pay-pb-1', number: 'PB/2026/00001', direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', docType: null,
    status: 'POSTED', amount: '1000.00', allocated: '1000.00', unallocated: '0.00', date: '2026-12-02', register: null,
    counterparty: { id: 'cp-polnoc', name: 'Hurtownia Północ Sp. z o.o.', nip: '5842751079' }, partyName: null,
    description: 'Zaliczka do zamówienia', bankReference: 'PL61 1090 1014 0000 0712 1981 2874', splitPayment: false, warnings: [],
    reverses: null, reversedBy: null, createdAt: '2026-12-02T09:00:00Z', createdByEmail: FIXTURE_USER, cancelledAt: null,
    cancelledByEmail: null, cancelReason: null,
    allocations: [
      allocation({ id: 'al-1', paymentId: 'pay-pb-1', paymentNumber: 'PB/2026/00001', targetType: 'SALES_INVOICE', targetId: 'inv-zal-12-1', targetNumber: 'FZ/2026/12/0001', amount: '1000.00', origin: 'ADVANCE_INVOICE', actions: { canRelease: true }, targetKind: 'ADVANCE', targetFaKind: 'ZAL' }),
    ],
    actions: { canCancel: true, canStorno: false, canAllocate: false, canPrint: false },
  },
  {
    id: 'pay-kp-1', number: 'KP/K1/2026/0001', direction: 'IN', method: 'CASH', purpose: 'COUNTERPARTY', docType: 'KP',
    status: 'POSTED', amount: '800.00', allocated: '0.00', unallocated: '800.00', date: '2026-12-02',
    register: { id: 'reg-k1', code: 'K1', name: 'Kasa główna' },
    counterparty: { id: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.', nip: '5811004433' }, partyName: null,
    description: 'Wpłata gotówką', bankReference: null, splitPayment: false, warnings: [], reverses: null, reversedBy: null,
    createdAt: '2026-12-02T10:15:00Z', createdByEmail: FIXTURE_USER, cancelledAt: null, cancelledByEmail: null, cancelReason: null,
    allocations: [], actions: { canCancel: false, canStorno: true, canAllocate: true, canPrint: true },
  },
  {
    id: 'pay-kw-1', number: 'KW/K1/2026/0001', direction: 'OUT', method: 'CASH', purpose: 'OTHER', docType: 'KW',
    status: 'POSTED', amount: '150.00', allocated: '0.00', unallocated: '0.00', date: '2026-12-02',
    register: { id: 'reg-k1', code: 'K1', name: 'Kasa główna' }, counterparty: null, partyName: 'Papierniczy Biuro-Max',
    description: 'Materiały biurowe', bankReference: null, splitPayment: false, warnings: [], reverses: null, reversedBy: null,
    createdAt: '2026-12-02T11:40:00Z', createdByEmail: FIXTURE_USER, cancelledAt: null, cancelledByEmail: null, cancelReason: null,
    allocations: [], actions: { canCancel: false, canStorno: true, canAllocate: false, canPrint: true },
  },
  {
    id: 'pay-pb-2', number: 'PB/2026/00002', direction: 'OUT', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', docType: null,
    status: 'POSTED', amount: '1000.00', allocated: '1000.00', unallocated: '0.00', date: '2026-11-25', register: null,
    counterparty: { id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', nip: '7010012345' }, partyName: null,
    description: 'Zaliczka na fakturę DR/11/2026/118', bankReference: 'PL27 1140 2004 0000 3002 0135 5387', splitPayment: false,
    warnings: [], reverses: null, reversedBy: null, createdAt: '2026-11-25T08:00:00Z', createdByEmail: FIXTURE_USER,
    cancelledAt: null, cancelledByEmail: null, cancelReason: null,
    allocations: [
      allocation({ id: 'al-2', paymentId: 'pay-pb-2', paymentNumber: 'PB/2026/00002', paymentDate: '2026-11-25', targetType: 'PURCHASE_INVOICE', targetId: 'pi-118', targetNumber: 'DR/11/2026/118', amount: '1000.00', createdAt: '2026-11-25T08:00:00Z', targetKind: 'INVOICE' }),
    ],
    actions: { canCancel: true, canStorno: false, canAllocate: false, canPrint: false },
  },
]);

export const purchaseInvoiceFixtures = createFixtureCollection<PurchaseInvoiceView>(() => [
  {
    id: 'pi-118', kind: 'INVOICE', status: 'REGISTERED', number: 'DR/11/2026/118', ksefNumber: null,
    counterparty: { id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', nip: '7010012345' },
    issueDate: '2026-11-05', receivedDate: '2026-11-06', dueDate: '2026-11-20', net: '4000.00', vat: '920.00', gross: '4920.00',
    adjustments: '0.00', payable: '4920.00', settled: '1000.00', open: '3920.00', paymentStatus: 'PARTIALLY_PAID',
    daysOverdue: daysBetween('2026-11-20', todayIso()), splitPayment: false, purchaseOrder: null, note: null, corrections: [],
    allocations: [
      allocation({ id: 'al-2', paymentId: 'pay-pb-2', paymentNumber: 'PB/2026/00002', paymentDate: '2026-11-25', targetType: 'PURCHASE_INVOICE', targetId: 'pi-118', targetNumber: 'DR/11/2026/118', amount: '1000.00', createdAt: '2026-11-25T08:00:00Z', targetKind: 'INVOICE' }),
    ],
    createdAt: '2026-11-06T08:00:00Z', createdByEmail: FIXTURE_USER, cancelledAt: null, cancelReason: null,
    actions: { canEdit: true, canEditAmounts: false, canCorrect: true, canCancel: true, canPay: true, canRefund: false },
  },
]);

/** Sales invoices of the settlement fixtures that are not WS-3 direct invoices (an allocation can settle them). */
export const salesItemFixtures = createFixtureCollection<OpenItemView>(() => [
  {
    side: 'RECEIVABLE', targetType: 'SALES_INVOICE', id: 'inv-fv-10-77', number: 'FV/2026/10/00077', kind: 'DIRECT', faKind: 'ROZ',
    counterpartyId: 'cp-nadmorski', counterpartyName: 'Sklep Nadmorski s.c.', issueDate: '2026-10-27', dueDate: '2026-11-10',
    payable: '1230.00', settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID', daysOverdue: daysBetween('2026-11-10', todayIso()),
    bucket: bucketOf(daysBetween('2026-11-10', todayIso())), interestEstimate: null, splitPayment: false,
  },
]);

export const auditFixtures = createFixtureCollection<AuditEntryView>(() => [
  { id: 'aud-1', at: '2026-12-03T07:30:00Z', actorEmail: FIXTURE_USER, action: 'REPORT_CLOSED', entityType: 'CASH_REPORT', entityId: 'rk-1', entityNumber: 'RK/K1/2026/001', details: { periodTo: '2026-12-02', closingBalance: '2650.00' } },
  { id: 'aud-2', at: '2026-12-02T10:15:00Z', actorEmail: FIXTURE_USER, action: 'PAYMENT_POSTED', entityType: 'PAYMENT', entityId: 'pay-kp-1', entityNumber: 'KP/K1/2026/0001', details: { amount: '800.00', method: 'CASH' } },
  { id: 'aud-3', at: '2026-12-02T09:00:00Z', actorEmail: FIXTURE_USER, action: 'PAYMENT_POSTED', entityType: 'PAYMENT', entityId: 'pay-pb-1', entityNumber: 'PB/2026/00001', details: { amount: '1000.00', method: 'BANK_TRANSFER' } },
]);

// ---------------------------------------------------------------- views derived from the collections

export const summaryOfPayment = (p: PaymentView): PaymentSummary => ({
  id: p.id, number: p.number, direction: p.direction, method: p.method, docType: p.docType, status: p.status, amount: p.amount,
  unallocated: p.unallocated, date: p.date, registerCode: p.register?.code ?? null, counterpartyId: p.counterparty?.id ?? null,
  counterpartyName: p.counterparty?.name ?? null, partyName: p.partyName, description: p.description, warnings: p.warnings,
  createdByEmail: p.createdByEmail, reversesNumber: p.reverses?.number ?? null, reversedByNumber: p.reversedBy?.number ?? null,
});

export const summaryOfPurchase = (p: PurchaseInvoiceView): PurchaseInvoiceSummary => ({
  id: p.id, kind: p.kind, status: p.status, number: p.number, counterpartyId: p.counterparty.id, counterpartyName: p.counterparty.name,
  issueDate: p.issueDate, dueDate: p.dueDate, gross: p.gross, payable: p.payable, open: p.open, paymentStatus: p.paymentStatus,
  daysOverdue: p.daysOverdue, purchaseOrderNumber: p.purchaseOrder?.number ?? null,
});

const signed = (value: string | null | undefined) => toGrosze(value) ?? 0n;

/** Settlement items (open ≠ 0) of both sides: WS-3 direct invoices, the extra sales items and registered supplier invoices. */
export function openItemsOf(today = todayIso()): OpenItemView[] {
  const direct: OpenItemView[] = directInvoiceFixtures
    .all()
    .filter(i => (i.kind === 'DIRECT' || i.kind === 'ADVANCE') && i.status === 'ISSUED' && i.open !== null && signed(i.open) !== 0n)
    .map(i => ({
      side: 'RECEIVABLE' as const, targetType: 'SALES_INVOICE' as const, id: i.id, number: i.number, kind: i.kind, faKind: i.faKind,
      counterpartyId: i.counterpartyId ?? '', counterpartyName: i.buyer.name, issueDate: i.issuedAt.slice(0, 10), dueDate: i.dueDate,
      payable: i.payable!, settled: i.settled!, open: i.open!, paymentStatus: i.paymentStatus, daysOverdue: i.daysOverdue,
      bucket: bucketOf(i.daysOverdue), interestEstimate: null, splitPayment: i.splitPayment,
    }));
  const purchases: OpenItemView[] = purchaseInvoiceFixtures
    .all()
    .filter(p => p.kind === 'INVOICE' && p.status === 'REGISTERED' && signed(p.open) !== 0n)
    .map(p => {
      const days = p.dueDate === null || signed(p.open) <= 0n ? 0 : Math.max(0, daysBetween(p.dueDate, today));
      return {
        side: 'PAYABLE' as const, targetType: 'PURCHASE_INVOICE' as const, id: p.id, number: p.number, kind: 'INVOICE', faKind: null,
        counterpartyId: p.counterparty.id, counterpartyName: p.counterparty.name, issueDate: p.issueDate, dueDate: p.dueDate,
        payable: p.payable, settled: p.settled, open: p.open, paymentStatus: p.paymentStatus, daysOverdue: days, bucket: bucketOf(days),
        interestEstimate: null, splitPayment: p.splitPayment,
      };
    });
  return [...direct, ...salesItemFixtures.all().filter(i => signed(i.open) !== 0n), ...purchases];
}

const sumOf = (values: bigint[]) => values.reduce((a, b) => a + b, 0n);

export function balanceRows(items = openItemsOf()): CounterpartyBalanceRow[] {
  const payments = paymentFixtures.all().filter(p => p.status === 'POSTED' && p.counterparty);
  const ids = new Set([...items.map(i => i.counterpartyId), ...payments.map(p => p.counterparty!.id)]);
  return [...ids].map(id => {
    const mine = items.filter(i => i.counterpartyId === id);
    const sales = mine.filter(i => i.side === 'RECEIVABLE' && signed(i.open) > 0n);
    const buys = mine.filter(i => i.side === 'PAYABLE' && signed(i.open) > 0n);
    const overdue = (list: OpenItemView[]) => list.filter(i => (i.daysOverdue ?? 0) > 0);
    const ofCp = payments.filter(p => p.counterparty!.id === id);
    const unallocated = (direction: 'IN' | 'OUT') => sumOf(ofCp.filter(p => p.direction === direction).map(p => signed(p.unallocated)));
    const receivable = sumOf(sales.map(i => signed(i.open)));
    const payable = sumOf(buys.map(i => signed(i.open)));
    const signedSales = sumOf(mine.filter(i => i.side === 'RECEIVABLE').map(i => signed(i.open)));
    const signedBuys = sumOf(mine.filter(i => i.side === 'PAYABLE').map(i => signed(i.open)));
    const overdueDays = [...overdue(sales), ...overdue(buys)].map(i => i.daysOverdue!);
    const card = cardOf(id);
    return {
      counterpartyId: id, name: card?.name ?? mine[0]?.counterpartyName ?? ofCp[0]?.counterparty?.name ?? id, nip: card?.nip ?? null,
      receivableOpen: fromGrosze(receivable), receivableOverdue: fromGrosze(sumOf(overdue(sales).map(i => signed(i.open)))),
      payableOpen: fromGrosze(payable), payableOverdue: fromGrosze(sumOf(overdue(buys).map(i => signed(i.open)))),
      unallocatedIn: fromGrosze(unallocated('IN')), unallocatedOut: fromGrosze(unallocated('OUT')),
      // M6 (plus: they owe us): sales open − purchase open − unallocated IN + unallocated OUT
      net: fromGrosze(signedSales - signedBuys - unallocated('IN') + unallocated('OUT')),
      oldestOverdueDays: overdueDays.length ? Math.max(...overdueDays) : null,
      lastPaymentDate: ofCp.map(p => p.date).sort().at(-1) ?? null, interestEstimate: null,
    };
  });
}

export function agingOf(side: SettlementSide, items = openItemsOf(), today = todayIso()): AgingView {
  const buckets: AgingBucket[] = ['NOT_DUE', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS'];
  const mine = items.filter(i => i.side === side && signed(i.open) > 0n && i.bucket !== null);
  const rows = [...new Set(mine.map(i => i.counterpartyId))].map(id => {
    const list = mine.filter(i => i.counterpartyId === id);
    const amounts: Record<string, string> = {};
    for (const b of buckets) amounts[b] = fromGrosze(sumOf(list.filter(i => i.bucket === b).map(i => signed(i.open))));
    return { counterpartyId: id, name: list[0]!.counterpartyName, amounts, total: fromGrosze(sumOf(list.map(i => signed(i.open)))) };
  });
  const totals: Record<string, string> = {};
  for (const b of buckets) totals[b] = fromGrosze(sumOf(rows.map(r => signed(r.amounts[b]))));
  totals.total = fromGrosze(sumOf(rows.map(r => signed(r.total))));
  return { side, asOf: today, buckets, rows, totals };
}

export function exceptionsOf(items = openItemsOf()): ExceptionRow[] {
  const rows: ExceptionRow[] = [];
  for (const i of items) {
    if (i.kind === 'ADVANCE' && signed(i.open) > 0n) {
      rows.push({ type: 'ADVANCE_WITHOUT_PAYMENT', counterpartyId: i.counterpartyId, counterpartyName: i.counterpartyName, documentId: i.id, documentNumber: i.number, amount: i.open, date: i.issueDate });
    } else if (signed(i.open) < 0n) {
      rows.push({ type: 'TO_REFUND', counterpartyId: i.counterpartyId, counterpartyName: i.counterpartyName, documentId: i.id, documentNumber: i.number, amount: i.open, date: i.issueDate });
    }
  }
  for (const p of paymentFixtures.all().filter(x => x.status === 'POSTED')) {
    if (p.counterparty && signed(p.unallocated) > 0n) {
      rows.push({ type: 'UNALLOCATED_PAYMENT', counterpartyId: p.counterparty.id, counterpartyName: p.counterparty.name, documentId: p.id, documentNumber: p.number, amount: p.unallocated, date: p.date });
    }
    if (p.warnings.length > 0) {
      rows.push({ type: 'ACKNOWLEDGED_WARNING', counterpartyId: p.counterparty?.id ?? null, counterpartyName: p.counterparty?.name ?? null, documentId: p.id, documentNumber: p.number, amount: p.amount, date: p.date });
    }
  }
  return rows;
}

/** Runs a fixture write all or nothing: on a throw every settlement collection (and the direct invoices) is put back. */
export function atomically<T>(write: () => T): T {
  const saved = {
    registers: cashRegisterFixtures.all(), reports: cashReportFixtures.all(), payments: paymentFixtures.all(), purchases: purchaseInvoiceFixtures.all(),
    sales: salesItemFixtures.all(), audit: auditFixtures.all(), direct: directInvoiceFixtures.all(),
  };
  try {
    return write();
  } catch (error) {
    cashRegisterFixtures.set(saved.registers);
    cashReportFixtures.set(saved.reports);
    paymentFixtures.set(saved.payments);
    purchaseInvoiceFixtures.set(saved.purchases);
    salesItemFixtures.set(saved.sales);
    auditFixtures.set(saved.audit);
    directInvoiceFixtures.set(saved.direct);
    throw error;
  }
}
