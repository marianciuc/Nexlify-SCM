import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import useAuthStore from '@/service/auth/auth-store';

import { directKeys } from './direct-invoices';
import {
  useCancelPurchaseInvoice,
  useCorrectPurchaseInvoice,
  usePurchaseInvoice,
  usePurchaseInvoices,
  useSavePurchaseInvoice,
} from './purchase-invoices';
import {
  useAging,
  useAllocatePayment,
  useAllocationProposal,
  useArchiveCashRegister,
  useCancelPayment,
  useCashRegister,
  useCashRegisters,
  useCashReport,
  useCashReports,
  useCloseCashReport,
  useCounterpartyBalances,
  useCounterpartySettlement,
  useFinanceAudit,
  useInvoiceAllocations,
  useOpenItems,
  usePayment,
  usePaymentJournal,
  useRegisterPayment,
  useReleaseAllocation,
  useReopenCashReport,
  useSaveCashRegister,
  useSettlementExceptions,
  useStornoPayment,
} from './settlements';
import {
  agingOf,
  auditFixtures,
  balanceRows,
  cashRegisterFixtures,
  cashReportFixtures,
  exceptionsOf,
  openItemsOf,
  paymentFixtures,
  purchaseInvoiceFixtures,
  summaryOfPayment,
  summaryOfPurchase,
  todayIso,
} from './settlements-fixtures';
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});

const BILLING = resolve(process.cwd(), '../backend/billing/src/main/java/com/marianciuc/nexifly/billing');

/** Record name → component names, read from the Java source (`public record Name(Type a, List<X> b) {`). */
function recordsOf(file: string): Record<string, string[]> {
  const source = readFileSync(resolve(BILLING, file), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const records: Record<string, string[]> = {};
  for (const m of source.matchAll(/public record (\w+)\(([^)]*)\)/g)) {
    const parts: string[] = [];
    let depth = 0;
    let current = '';
    for (const ch of m[2]!) {
      if (ch === '<') depth += 1;
      if (ch === '>') depth -= 1;
      if (ch === ',' && depth === 0) {
        parts.push(current);
        current = '';
      } else current += ch;
    }
    parts.push(current);
    records[m[1]!] = parts.map(part => part.trim().split(/\s+/).at(-1)!).filter(Boolean);
  }
  return records;
}

const BACKEND = { ...recordsOf('settlement/SettlementDtos.java'), ...recordsOf('settlement/payables/PurchaseInvoiceDtos.java') };

const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: string) => {
  const components = BACKEND[name];
  if (!components?.length) throw new Error(`record ${name} not found in the Java sources`);
  return [...components].sort();
};
const is = (value: object, name: string) => expect(keysOf(value), name).toEqual(expected(name));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

function wrapperWith(client: QueryClient) {
  return function Wrapper({ children }: { children: React.ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
  };
}

type Allocation = (typeof paymentFixtures extends { all(): (infer P)[] } ? P : never)['allocations'][number];
const expectAllocation = (a: Allocation) => {
  is(a, 'AllocationView');
  is(a.actions, 'AllocationActions');
};

function expectPayment(p: ReturnType<typeof paymentFixtures.all>[number]) {
  is(p, 'PaymentView');
  is(p.actions, 'PaymentActions');
  if (p.register) is(p.register, 'RegisterRef');
  if (p.counterparty) is(p.counterparty, 'PartyRef');
  if (p.reverses) is(p.reverses, 'DocRef');
  if (p.reversedBy) is(p.reversedBy, 'DocRef');
  p.allocations.forEach(expectAllocation);
  is(summaryOfPayment(p), 'PaymentSummary');
}

function expectRegister(r: ReturnType<typeof cashRegisterFixtures.all>[number]) {
  is(r, 'CashRegisterView');
  is(r.actions, 'RegisterActions');
  is(r.today, 'DayTotals');
  if (r.lastReport) is(r.lastReport, 'ReportRef');
}

function expectReport(r: ReturnType<typeof cashReportFixtures.all>[number]) {
  is(r, 'CashReportView');
  is(r.actions, 'ReportActions');
  for (const line of r.lines ?? []) is(line, 'ReportLine');
}

function expectPurchase(p: ReturnType<typeof purchaseInvoiceFixtures.all>[number]) {
  is(p, 'PurchaseInvoiceView');
  is(p.actions, 'PurchaseActions');
  is(p.counterparty, 'PartyRef');
  if (p.purchaseOrder) is(p.purchaseOrder, 'OrderRef');
  for (const c of p.corrections) is(c, 'PurchaseCorrectionRef');
  p.allocations.forEach(expectAllocation);
  is(summaryOfPurchase(p), 'PurchaseInvoiceSummary');
}

describe('settlement fixtures', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    expect(Object.keys(BACKEND)).toEqual(expect.arrayContaining(['PaymentView', 'CounterpartyBalanceRow', 'OpenItemView', 'PurchaseInvoiceView', 'AgingView']));
    // interestEstimate was added as the last field of the balance row
    expect(BACKEND.CounterpartyBalanceRow!.at(-1)).toBe('interestEstimate');

    cashRegisterFixtures.all().forEach(expectRegister);
    cashReportFixtures.all().forEach(expectReport);
    paymentFixtures.all().forEach(expectPayment);
    purchaseInvoiceFixtures.all().forEach(expectPurchase);
    auditFixtures.all().forEach(a => is(a, 'AuditEntryView'));
    balanceRows().forEach(b => is(b, 'CounterpartyBalanceRow'));
    openItemsOf().forEach(i => is(i, 'OpenItemView'));
    exceptionsOf().forEach(e => is(e, 'ExceptionRow'));
    for (const side of ['RECEIVABLE', 'PAYABLE'] as const) {
      const aging = agingOf(side);
      is(aging, 'AgingView');
      aging.rows.forEach(r => is(r, 'AgingRow'));
    }

    // the seeds exercise the nested shapes at all (an empty list would prove nothing)
    expect(cashRegisterFixtures.all()).toHaveLength(2);
    expect(cashRegisterFixtures.all().some(r => r.lastReport !== null)).toBe(true);
    expect(cashReportFixtures.all().some(r => (r.lines ?? []).length > 0)).toBe(true);
    expect(paymentFixtures.all().some(p => p.allocations.length > 0)).toBe(true);
    expect(paymentFixtures.all().map(p => p.docType)).toEqual(expect.arrayContaining(['KP', 'KW', null]));
    expect(purchaseInvoiceFixtures.all().some(p => p.allocations.length > 0)).toBe(true);
    expect(agingOf('RECEIVABLE').rows.length).toBeGreaterThan(0);
    expect(agingOf('PAYABLE').rows.length).toBeGreaterThan(0);
    expect(new Set(exceptionsOf().map(e => e.type))).toEqual(new Set(['ADVANCE_WITHOUT_PAYMENT', 'UNALLOCATED_PAYMENT']));
  });

  it('seedNumbersAreThoseOfSpecSection10', () => {
    const k1 = cashRegisterFixtures.find(r => r.code === 'K1')!;
    expect([k1.openingBalance, k1.balance]).toEqual(['2000.00', '2650.00']);
    const rk = cashReportFixtures.find(r => r.number === 'RK/K1/2026/001')!;
    expect([rk.openingBalance, rk.totalIn, rk.totalOut, rk.closingBalance]).toEqual(['2000.00', '800.00', '150.00', '2650.00']);
    const byNumber = (n: string) => paymentFixtures.find(p => p.number === n)!;
    expect([byNumber('PB/2026/00001').amount, byNumber('PB/2026/00001').allocated]).toEqual(['1000.00', '1000.00']);
    expect([byNumber('KP/K1/2026/0001').amount, byNumber('KP/K1/2026/0001').unallocated]).toEqual(['800.00', '800.00']);
    expect(byNumber('KW/K1/2026/0001').amount).toBe('150.00');
    const pi = purchaseInvoiceFixtures.find(p => p.number === 'DR/11/2026/118')!;
    expect([pi.gross, pi.settled, pi.open]).toEqual(['4920.00', '1000.00', '3920.00']);
    expect(pi.daysOverdue).toBeGreaterThan(0);
  });

  it('everyQueryHookAnswersInFixtureMode', async () => {
    const answer = async <T,>(hook: () => { data: T | undefined }): Promise<T> => {
      const { result } = renderHook(hook, { wrapper });
      await waitFor(() => expect(result.current.data).toBeDefined());
      return result.current.data!;
    };

    (await answer(() => useCashRegisters())).forEach(expectRegister);
    expect(await answer(() => useCashRegisters('ARCHIVED'))).toEqual([]);
    expectRegister(await answer(() => useCashRegister('reg-k1')));
    const reports = await answer(() => useCashReports('reg-k1', 0));
    expect(reports.content).toHaveLength(1);
    expect(reports.content[0]!.lines).toBeNull();
    reports.content.forEach(r => is(r, 'CashReportView'));
    expectReport(await answer(() => useCashReport('rk-1')));

    const journal = await answer(() => usePaymentJournal({}));
    expect(journal.content).toHaveLength(4);
    journal.content.forEach(p => is(p, 'PaymentSummary'));
    expect((await answer(() => usePaymentJournal({ direction: 'OUT', method: 'CASH' }))).content.map(p => p.number)).toEqual(['KW/K1/2026/0001']);
    expect((await answer(() => usePaymentJournal({ unallocatedOnly: true }))).content.map(p => p.number)).toEqual(['KP/K1/2026/0001']);
    expectPayment(await answer(() => usePayment('pay-pb-1')));
    (await answer(() => useInvoiceAllocations('pi-118'))).forEach(expectAllocation);

    const proposal = await answer(() => useAllocationProposal('cp-nadmorski', 'IN', '800.00'));
    expect(proposal.map(r => [r.targetNumber, r.amount])).toEqual([['FV/2026/10/00077', '800.00']]);
    proposal.forEach(r => is(r, 'ProposalRow'));

    const balances = await answer(() => useCounterpartyBalances({}));
    balances.content.forEach(b => is(b, 'CounterpartyBalanceRow'));
    const rolny = balances.content.find(b => b.counterpartyId === 'cp-rolny')!;
    expect([rolny.payableOpen, rolny.payableOverdue, rolny.net]).toEqual(['3920.00', '3920.00', '-3920.00']);
    const nadmorski = balances.content.find(b => b.counterpartyId === 'cp-nadmorski')!;
    // 1 230,00 open − 800,00 paid and not allocated (M6)
    expect([nadmorski.receivableOpen, nadmorski.unallocatedIn, nadmorski.net]).toEqual(['1230.00', '800.00', '430.00']);
    expect((await answer(() => useCounterpartyBalances({ overdueOnly: true }))).content.map(b => b.counterpartyId).sort()).toEqual(['cp-nadmorski', 'cp-rolny']);

    const view = await answer(() => useCounterpartySettlement('cp-nadmorski'));
    is(view, 'CounterpartySettlementView');
    is(view.counterparty, 'CounterpartyCard');
    is(view.summary, 'CounterpartyBalanceRow');
    expect(view.receivables).toHaveLength(1);
    expect(view.unallocatedPayments).toHaveLength(1);
    expect(view.recentPayments.length).toBeGreaterThan(0);
    view.receivables.forEach(i => is(i, 'OpenItemView'));
    [...view.unallocatedPayments, ...view.recentPayments].forEach(p => is(p, 'PaymentSummary'));
    view.exceptions.forEach(e => is(e, 'ExceptionRow'));

    const items = await answer(() => useOpenItems({ side: 'PAYABLE' }));
    expect(items.content.map(i => i.number)).toEqual(['DR/11/2026/118']);
    expect((await answer(() => useOpenItems({ side: 'RECEIVABLE', bucket: 'D1_30' }))).content.every(i => i.bucket === 'D1_30')).toBe(true);
    is(await answer(() => useAging('PAYABLE')), 'AgingView');
    (await answer(() => useSettlementExceptions(0))).content.forEach(e => is(e, 'ExceptionRow'));
    const audit = await answer(() => useFinanceAudit({ entityType: 'PAYMENT' }));
    expect(audit.content).toHaveLength(2);
    audit.content.forEach(a => is(a, 'AuditEntryView'));

    const purchases = await answer(() => usePurchaseInvoices({}));
    expect(purchases.content).toHaveLength(1);
    purchases.content.forEach(p => is(p, 'PurchaseInvoiceSummary'));
    expectPurchase(await answer(() => usePurchaseInvoice('pi-118')));
  });

  it('auditFixtureHonoursTheDateRange', async () => {
    const { result } = renderHook(() => useFinanceAudit({ from: '2026-12-03', to: '2026-12-03' }), { wrapper });
    await waitFor(() => expect(result.current.data).toBeDefined());
    expect(result.current.data!.content.map(a => a.id)).toEqual(['aud-1']);
  });

  it('allocationProposalWaitsForAPositiveAmount', async () => {
    for (const amount of ['', '0', '0.00', 'abc']) {
      const { result } = renderHook(() => useAllocationProposal('cp-nadmorski', 'IN', amount), { wrapper });
      expect(result.current.fetchStatus, amount).toBe('idle');
    }
    const { result } = renderHook(() => useAllocationProposal(undefined, 'IN', '10.00'), { wrapper });
    expect(result.current.fetchStatus).toBe('idle');
  });
});

describe('settlement fixture mutations follow the server rules', () => {
  it('aCashReceiptRaisesTheBalanceAndAutoAllocatesTheOldestInvoiceFirst', async () => {
    const register = renderHook(() => useRegisterPayment(), { wrapper });
    const created = await register.result.current.mutateAsync({
      idempotencyKey: 'k1',
      input: { direction: 'IN', method: 'CASH', purpose: 'COUNTERPARTY', amount: '1500.00', date: '2026-12-04', registerId: 'reg-k2', counterpartyId: 'cp-nadmorski', autoAllocate: true },
    });
    expectPayment(created);
    expect(created.docType).toBe('KP');
    expect(created.number).toMatch(/^KP\/K2\/\d{4}\/\d{4}$/);
    // 1 230,00 settles FV/2026/10/00077, 270,00 stays unallocated
    expect([created.allocated, created.unallocated]).toEqual(['1230.00', '270.00']);
    expect(created.allocations.map(a => [a.targetNumber, a.amount, a.origin])).toEqual([['FV/2026/10/00077', '1230.00', 'AUTO']]);
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k2')!.balance).toBe('2000.00');
    expect(openItemsOf().some(i => i.number === 'FV/2026/10/00077')).toBe(false);
  });

  it('aWithdrawalBelowZeroIsRefusedAndABadCombinationIsInvalid', async () => {
    const register = renderHook(() => useRegisterPayment(), { wrapper });
    await expect(
      register.result.current.mutateAsync({
        idempotencyKey: 'k1',
        input: { direction: 'OUT', method: 'CASH', purpose: 'OTHER', amount: '600.00', date: '2026-12-04', registerId: 'reg-k2', description: 'Zakupy' },
      })
    ).rejects.toMatchObject({ status: 409, code: 'CASH_INSUFFICIENT_FUNDS' });
    await expect(
      register.result.current.mutateAsync({
        idempotencyKey: 'k2',
        input: { direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', amount: '10.00', date: '2026-12-04', registerId: 'reg-k2', counterpartyId: 'cp-polnoc', description: 'x' },
      })
    ).rejects.toMatchObject({ status: 422, code: 'PAYMENT_INPUT_INVALID' });
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k2')!.balance).toBe('500.00');
  });

  it('allocateReleaseAndCancelMoveTheMoneyBackAndForth', async () => {
    const allocate = renderHook(() => useAllocatePayment(), { wrapper });
    const release = renderHook(() => useReleaseAllocation(), { wrapper });
    const cancel = renderHook(() => useCancelPayment(), { wrapper });

    const allocated = await allocate.result.current.mutateAsync({
      id: 'pay-kp-1', idempotencyKey: 'a1', input: { allocations: [{ targetType: 'SALES_INVOICE', targetId: 'inv-fv-10-77', amount: '500.00' }] },
    });
    expectPayment(allocated);
    expect([allocated.allocated, allocated.unallocated]).toEqual(['500.00', '300.00']);
    expect(openItemsOf().find(i => i.id === 'inv-fv-10-77')!.open).toBe('730.00');
    await expect(
      allocate.result.current.mutateAsync({ id: 'pay-kp-1', idempotencyKey: 'a2', input: { allocations: [{ targetType: 'SALES_INVOICE', targetId: 'inv-fv-10-77', amount: '400.00' }] } })
    ).rejects.toMatchObject({ status: 409, code: 'ALLOCATION_EXCEEDS_PAYMENT' });

    const released = await release.result.current.mutateAsync({ id: allocated.allocations[0]!.id, idempotencyKey: 'r1', input: { reason: 'pomyłka' } });
    expect([released.allocated, released.unallocated]).toEqual(['0.00', '800.00']);
    expect(released.allocations[0]).toMatchObject({ status: 'RELEASED', releaseReason: 'pomyłka' });
    await expect(release.result.current.mutateAsync({ id: allocated.allocations[0]!.id, idempotencyKey: 'r2', input: { reason: 'x' } })).rejects.toMatchObject({
      status: 409, code: 'ALLOCATION_ALREADY_RELEASED',
    });
    await expect(cancel.result.current.mutateAsync({ id: 'pay-kp-1', idempotencyKey: 'c0', input: { reason: ' ' } })).rejects.toMatchObject({ status: 400, code: 'VALIDATION_FAILED' });

    // KP of a closed period cannot be cancelled, a PB can
    await expect(cancel.result.current.mutateAsync({ id: 'pay-kp-1', idempotencyKey: 'c1', input: { reason: 'błąd' } })).rejects.toMatchObject({
      status: 409, code: 'CASH_CANCEL_NOT_ALLOWED',
    });
    const cancelled = await cancel.result.current.mutateAsync({ id: 'pay-pb-2', idempotencyKey: 'c2', input: { reason: 'zły przelew' } });
    expect(cancelled).toMatchObject({ status: 'CANCELLED', cancelReason: 'zły przelew' });
    expect(purchaseInvoiceFixtures.find(p => p.id === 'pi-118')).toMatchObject({ settled: '0.00', open: '4920.00', paymentStatus: 'UNPAID' });
    await expect(cancel.result.current.mutateAsync({ id: 'pay-pb-2', idempotencyKey: 'c3', input: { reason: 'jeszcze raz' } })).rejects.toMatchObject({
      status: 409, code: 'PAYMENT_NOT_POSTED',
    });
  });

  it('stornoOfACashDocumentInAClosedReportCreatesTheOppositeDocument', async () => {
    const storno = renderHook(() => useStornoPayment(), { wrapper });
    // KP 800,00 of the closed RK: the opposite KW needs 800,00 in the register (2 650,00 there)
    const created = await storno.result.current.mutateAsync({ id: 'pay-kp-1', idempotencyKey: 's1', input: { date: '2026-12-04', reason: 'błędny dokument' } });
    expectPayment(created);
    expect(created).toMatchObject({ direction: 'OUT', docType: 'KW', amount: '800.00', reverses: { id: 'pay-kp-1', number: 'KP/K1/2026/0001' } });
    expect(paymentFixtures.find(p => p.id === 'pay-kp-1')!.reversedBy).toEqual({ id: created.id, number: created.number });
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k1')!.balance).toBe('1850.00');
    await expect(storno.result.current.mutateAsync({ id: 'pay-kp-1', idempotencyKey: 's2', input: { date: '2026-12-04', reason: 'jeszcze raz' } })).rejects.toMatchObject({
      status: 409, code: 'CASH_STORNO_NOT_ALLOWED',
    });
    await expect(storno.result.current.mutateAsync({ id: 'pay-pb-1', idempotencyKey: 's3', input: { date: '2026-12-04', reason: 'przelew' } })).rejects.toMatchObject({
      status: 409, code: 'CASH_STORNO_NOT_ALLOWED',
    });
  });

  it('closingAndReopeningACashReportKeepsItsNumber', async () => {
    const register = renderHook(() => useRegisterPayment(), { wrapper });
    await register.result.current.mutateAsync({
      idempotencyKey: 'k1',
      input: { direction: 'IN', method: 'CASH', purpose: 'OTHER', amount: '100.00', date: todayDate(), registerId: 'reg-k2', description: 'Sprzedaż detaliczna' },
    });
    const close = renderHook(() => useCloseCashReport(), { wrapper });
    const closed = await close.result.current.mutateAsync({ registerId: 'reg-k2', idempotencyKey: 'c1', input: { periodTo: todayDate() } });
    expectReport(closed);
    expect(closed).toMatchObject({ number: 'RK/K2/' + todayDate().slice(0, 4) + '/001', openingBalance: '500.00', totalIn: '100.00', totalOut: '0.00', closingBalance: '600.00', status: 'CLOSED' });
    expect(closed.lines).toHaveLength(1);
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k2')!.lastReport?.number).toBe(closed.number);

    const reopen = renderHook(() => useReopenCashReport(), { wrapper });
    const reopened = await reopen.result.current.mutateAsync({ id: closed.id, idempotencyKey: 'o1', input: { reason: 'brakujący dokument' } });
    expect(reopened).toMatchObject({ status: 'REOPENED', reopenReason: 'brakujący dokument' });
    const again = await close.result.current.mutateAsync({ registerId: 'reg-k2', idempotencyKey: 'c2', input: { periodTo: todayDate() } });
    expect(again.number).toBe(closed.number);
  });

  it('registersAreSavedAndOnlyEmptyOnesArchived', async () => {
    const save = renderHook(() => useSaveCashRegister(), { wrapper });
    const archive = renderHook(() => useArchiveCashRegister(), { wrapper });
    const created = await save.result.current.mutateAsync({
      idempotencyKey: 'n1', input: { code: 'K3', name: 'Kasa nowa', openingDate: '2026-12-01', openingBalance: '0.00', note: null },
    });
    expectRegister(created);
    await expect(
      save.result.current.mutateAsync({ idempotencyKey: 'n2', input: { code: 'K3', name: 'Inna', openingDate: '2026-12-01', openingBalance: '0.00', note: null } })
    ).rejects.toMatchObject({ status: 409, code: 'CASH_REGISTER_CODE_TAKEN' });
    const renamed = await save.result.current.mutateAsync({
      id: created.id, idempotencyKey: 'n3', input: { code: 'K3', name: 'Kasa druga', openingDate: '2026-12-01', openingBalance: '0.00', note: 'x' },
    });
    expect(renamed.name).toBe('Kasa druga');
    await expect(archive.result.current.mutateAsync({ id: 'reg-k1', idempotencyKey: 'a1' })).rejects.toMatchObject({ status: 409, code: 'CASH_REGISTER_HAS_BALANCE' });
    expect((await archive.result.current.mutateAsync({ id: created.id, idempotencyKey: 'a2' })).status).toBe('ARCHIVED');
  });

  it('supplierInvoicesAreRegisteredCorrectedAndCancelled', async () => {
    const save = renderHook(() => useSavePurchaseInvoice(), { wrapper });
    const correct = renderHook(() => useCorrectPurchaseInvoice(), { wrapper });
    const cancel = renderHook(() => useCancelPurchaseInvoice(), { wrapper });
    const created = await save.result.current.mutateAsync({
      idempotencyKey: 'p1',
      input: { counterpartyId: 'cp-rolny', number: 'DR/12/2026/9', issueDate: '2026-12-01', dueDate: '2026-12-31', net: '100.00', vat: '23.00', gross: '123.00' },
    });
    expectPurchase(created);
    expect([created.payable, created.open, created.paymentStatus]).toEqual(['123.00', '123.00', 'UNPAID']);
    await expect(
      save.result.current.mutateAsync({
        idempotencyKey: 'p2',
        input: { counterpartyId: 'cp-rolny', number: 'DR/12/2026/9', issueDate: '2026-12-01', net: '100.00', vat: '23.00', gross: '123.00' },
      })
    ).rejects.toMatchObject({ status: 409, code: 'PURCHASE_INVOICE_DUPLICATE' });

    const corrected = await correct.result.current.mutateAsync({
      id: created.id, idempotencyKey: 'p3', input: { number: 'KDR/1', issueDate: '2026-12-02', net: '-10.00', vat: '-2.30', gross: '-12.30', reason: 'rabat' },
    });
    expectPurchase(corrected);
    expect([corrected.adjustments, corrected.payable, corrected.open]).toEqual(['-12.30', '110.70', '110.70']);
    expect(corrected.corrections).toHaveLength(1);

    const cancelled = await cancel.result.current.mutateAsync({ id: created.id, idempotencyKey: 'p4', input: { reason: 'pomyłka' } });
    expect(cancelled).toMatchObject({ status: 'CANCELLED', cancelReason: 'pomyłka', paymentStatus: 'NOT_APPLICABLE' });
    await expect(cancel.result.current.mutateAsync({ id: created.id, idempotencyKey: 'p5', input: { reason: 'jeszcze raz' } })).rejects.toMatchObject({
      status: 409, code: 'PURCHASE_INVOICE_NOT_REGISTERED',
    });
  });

  it('everyMutationRefreshesSettlementAndDirectInvoiceQueries', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    const spy = vi.spyOn(client, 'invalidateQueries');
    const { result } = renderHook(() => useRegisterPayment(), { wrapper: wrapperWith(client) });
    await act(async () => {
      await result.current.mutateAsync({
        idempotencyKey: 'k9',
        input: { direction: 'IN', method: 'CARD', purpose: 'OTHER', amount: '5.00', date: '2026-12-04', description: 'Karta' },
      });
    });
    const keys = spy.mock.calls.map(call => call[0]?.queryKey);
    expect(keys).toContainEqual(['billing', 'settlement', 'cmp-nowak']);
    expect(keys).toContainEqual(directKeys.all('cmp-nowak'));
  });
});

const todayDate = todayIso;
