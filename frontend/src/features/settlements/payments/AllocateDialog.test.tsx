import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { OpenItemView, PaymentView, ProposalRow } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { AllocateDialog } from './AllocateDialog';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const item = (id: string, number: string, open: string, due: string): OpenItemView => ({
  side: 'RECEIVABLE', targetType: 'SALES_INVOICE', id, number, kind: 'DIRECT', faKind: null, counterpartyId: 'cp-nadmorski', counterpartyName: 'Sklep Nadmorski s.c.',
  issueDate: '2026-10-01', dueDate: due, payable: open, settled: '0.00', open, paymentStatus: 'UNPAID', daysOverdue: 10, bucket: 'D1_30', interestEstimate: null, splitPayment: false,
});
const payment = (over: Partial<PaymentView> = {}): PaymentView => ({
  id: 'pay-kp-1', number: 'KP/K1/2026/0001', direction: 'IN', method: 'CASH', purpose: 'COUNTERPARTY', docType: 'KP', status: 'POSTED', amount: '800.00', allocated: '0.00',
  unallocated: '800.00', date: '2026-12-02', register: { id: 'reg-k1', code: 'K1', name: 'Kasa główna' }, counterparty: { id: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.', nip: '5811004433' },
  partyName: null, description: null, bankReference: null, splitPayment: false, warnings: [], reverses: null, reversedBy: null, createdAt: '2026-12-02T10:15:00Z',
  createdByEmail: 'anna@example.pl', cancelledAt: null, cancelledByEmail: null, cancelReason: null, allocations: [],
  actions: { canCancel: false, canStorno: true, canAllocate: true, canPrint: true }, ...over,
});
let items: OpenItemView[] = [];
let totalItems: number | null = null;
const PROPOSAL: ProposalRow[] = [{ targetType: 'SALES_INVOICE', targetId: 'inv-1', targetNumber: 'FV/2026/10/00077', amount: '800.00' }];
let calls: Call[] = [];
let posts: Array<() => Response> = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_FINANCE']);
  calls = [];
  posts = [];
  totalItems = null;
  items = [item('inv-1', 'FV/2026/10/00077', '1230.00', '2026-10-31'), item('inv-2', 'FV/2026/11/00012', '400.00', '2026-11-30')];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({ url, method, body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      if (method === 'POST') return posts.length > 0 ? posts.shift()!() : json(200, payment());
      if (url.includes('/allocation-proposal')) return json(200, PROPOSAL);
      if (url.includes('/open-items')) return json(200, { content: items, page: 0, size: 100, totalElements: totalItems ?? items.length, totalPages: 1 });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderDialog(over: Partial<PaymentView> = {}, onOpenChange: (open: boolean) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <AllocateDialog payment={payment(over)} open onOpenChange={onOpenChange} />
    </QueryClientProvider>
  );
}
const text = () => document.body.textContent?.replace(/\s/g, '') ?? '';
const posted = () => calls.filter(c => c.method === 'POST');
const rowInput = (number: string) => screen.getByRole('textbox', { name: `Kwota do rozliczenia ${number}` }) as HTMLInputElement;
const SAVE = /^(Rozlicz|Spróbuj ponownie)$/;
const submit = () => fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: SAVE }));

describe('AllocateDialog', () => {
  it('autoAndManualRows', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    expect(text()).toContain('Dorozliczenia:800,00zł');
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '100' } });
    expect(screen.getByTestId('allocation-left').textContent).toContain('700,00');

    // the FIFO proposal replaces the typed rows
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz automatycznie (najstarsze)' }));
    await waitFor(() => expect(rowInput('FV/2026/10/00077').value).toBe('800.00'));
    expect(screen.getByTestId('allocation-left').textContent).toContain('0,00');
    expect(calls.some(c => c.url.includes('allocation-proposal') && c.url.includes('direction=IN') && c.url.includes('amount=800.00'))).toBe(true);

    submit();
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]!.url).toContain('/payment-journal/pay-kp-1/allocations');
    expect(posted()[0]!.body).toEqual({ allocations: [{ targetType: 'SALES_INVOICE', targetId: 'inv-1', amount: '800.00' }] });
    expect(posted()[0]!.headers['Idempotency-Key']).toBeTruthy();
  });

  it('autoWithNothingToProposeSaysSo', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    const answer = PROPOSAL.splice(0);
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '100' } });
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz automatycznie (najstarsze)' }));
    expect((await screen.findByTestId('auto-nothing')).textContent).toContain('Faktury zaliczkowe wskaż ręcznie');
    expect(rowInput('FV/2026/10/00077').value).toBe('');
    // typing a row takes the note away again
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '100' } });
    expect(screen.queryByTestId('auto-nothing')).toBeNull();
    PROPOSAL.push(...answer);
  });

  it('needsAtLeastOneRowAndStaysWithinTheUnallocatedAmount', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    submit();
    expect(await screen.findByText('Wpisz kwotę przy co najmniej jednym dokumencie.')).toBeTruthy();
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '900' } });
    submit();
    expect(await screen.findByText('Suma rozliczeń przekracza nierozliczoną kwotę płatności.')).toBeTruthy();
    expect(posted()).toHaveLength(0);
  });

  it('exceedsOpen409ShownOnTheRow', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '800' } });
    // somebody else settled most of the invoice in the meantime: the server refuses, the refreshed list shows 300,00
    posts = [() => json(409, { status: 409, code: 'ALLOCATION_EXCEEDS_OPEN', title: 'x', detail: 'FV/2026/10/00077 accepts at most 300.00' })];
    items = [item('inv-1', 'FV/2026/10/00077', '300.00', '2026-10-31'), items[1]!];
    submit();
    const row = await screen.findByTestId('alloc-inv-1');
    await waitFor(() => expect(within(row).getByText(/przekracza to, co zostało do zapłaty: 300,00/)).toBeTruthy());
    // the other row is untouched and the dialog is still open
    expect(within(screen.getByTestId('alloc-inv-2')).queryByText(/przekracza/)).toBeNull();
    expect(screen.getByRole('dialog')).toBeTruthy();
    expect(text()).not.toContain('ALLOCATION_EXCEEDS_OPEN');
  });

  it('remainingNeverNegativeInGrosze', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    // 0,1 + 0,2 style sums are exact in grosze
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '0,10' } });
    fireEvent.change(rowInput('FV/2026/11/00012'), { target: { value: '0.20' } });
    expect(screen.getByTestId('allocation-left').textContent).toContain('799,70');
    // more than the payment has: shown as 0,00 with the reason, never a minus sign
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '800' } });
    expect(screen.getByTestId('allocation-left').textContent).toContain('0,00');
    expect(screen.getByTestId('allocation-left').textContent).not.toContain('-');
    expect(screen.getByTestId('allocation-left').textContent).not.toContain('−');
    // "Całość" of the second row takes at most what is left (nothing)
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz całość FV/2026/11/00012' }));
    expect(rowInput('FV/2026/11/00012').value).toBe('');
  });

  it('warningsNeedAcknowledgementUnderANewKey', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '800' } });
    posts = [() => json(422, { status: 422, code: 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED', title: 'x', warnings: ['SPLIT_PAYMENT'] }), () => json(200, payment())];
    submit();
    const block = await screen.findByTestId('payment-warnings');
    expect(block.textContent).toContain('podzieloną płatnością');
    const save = within(screen.getByRole('dialog')).getByRole('button', { name: SAVE });
    expect((save as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(within(block).getByRole('checkbox'));
    submit();
    await waitFor(() => expect(posted()).toHaveLength(2));
    expect(posted()[1]!.body).toMatchObject({ acknowledgedWarnings: ['SPLIT_PAYMENT'] });
    expect(posted()[1]!.headers['Idempotency-Key']).not.toBe(posted()[0]!.headers['Idempotency-Key']);
  });

  it('unknownOutcomeLocksTheFieldsAndRetriesTheSameRequest', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '800' } });
    posts = [() => json(503, { status: 503, code: 'DEPENDENCY_UNAVAILABLE', title: 'x' }), () => json(200, payment())];
    submit();
    expect(await screen.findByTestId('outcome-unknown')).toBeTruthy();
    expect(rowInput('FV/2026/10/00077').disabled).toBe(true);
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(posted()).toHaveLength(2));
    expect(posted()[1]!.headers['Idempotency-Key']).toBe(posted()[0]!.headers['Idempotency-Key']);
    expect(posted()[1]!.body).toEqual(posted()[0]!.body);
  });

  it('saysWhenOnlyPartOfTheOpenItemsAreShown', async () => {
    totalItems = 140;
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    expect(screen.getByTestId('open-items-capped').textContent).toMatch(/pierwsze 2 z 140/);
    expect(screen.getByTestId('open-items-capped').textContent).toMatch(/140/);
  });

  it('dropsARowWhoseDocumentVanishedAfterARefetchAndSaysSo', async () => {
    renderDialog();
    await screen.findByText('FV/2026/10/00077');
    fireEvent.change(rowInput('FV/2026/10/00077'), { target: { value: '800' } });
    posts = [() => json(409, { status: 409, code: 'ALLOCATION_EXCEEDS_OPEN', title: 'x' })];
    // the invoice was settled elsewhere in full: the refreshed list no longer has it
    items = [items[1]!];
    submit();
    expect((await screen.findByTestId('row-gone')).textContent?.length).toBeGreaterThan(10);
    expect(screen.queryByRole('textbox', { name: 'Kwota do rozliczenia FV/2026/10/00077' })).toBeNull();
    expect(screen.getByRole('dialog')).toBeTruthy();
    expect(text()).not.toContain('ALLOCATION_EXCEEDS_OPEN');
  });
});
