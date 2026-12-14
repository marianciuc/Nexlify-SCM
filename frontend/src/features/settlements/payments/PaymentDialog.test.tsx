import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CashRegisterView, OpenItemView, PaymentView, ProposalRow } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { PaymentDialog, type PaymentDialogProps } from './PaymentDialog';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
// the calendar popup and the searchable list are not drivable in jsdom: plain controls stand in (same value contract)
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, onChange, 'aria-label': label, disabled }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string; disabled?: boolean }) => (
    <input
      type='date'
      aria-label={label}
      disabled={disabled}
      value={value ? `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}` : ''}
      onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
    />
  ),
}));
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ value, onChange, disabled }: { value?: string | null; onChange: (c: { id: string; name: string } | null) => void; disabled?: boolean }) => (
    <button type='button' aria-label='Kontrahent' disabled={disabled} onClick={() => onChange({ id: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.' })}>
      {value ?? 'wybierz'}
    </button>
  ),
}));

const register = (over: Partial<CashRegisterView> = {}): CashRegisterView => ({
  id: 'reg-k1', code: 'K1', name: 'Kasa główna', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01', openingBalance: '2000.00',
  balance: '2650.00', openFrom: '2026-12-03', lastReport: null, today: { in: '0.00', out: '0.00' }, documentCount: 2,
  actions: { canOperate: true, canEdit: false, canArchive: false, canCloseReport: false }, note: null, ...over,
});
const item = (id: string, number: string, open: string, due: string): OpenItemView => ({
  side: 'RECEIVABLE', targetType: 'SALES_INVOICE', id, number, kind: 'DIRECT', faKind: null, counterpartyId: 'cp-nadmorski', counterpartyName: 'Sklep Nadmorski s.c.',
  issueDate: '2026-10-01', dueDate: due, payable: open, settled: '0.00', open, paymentStatus: 'UNPAID', daysOverdue: 10, bucket: 'D1_30', interestEstimate: null, splitPayment: false,
});
const OPEN_ITEMS = [item('inv-1', 'FV/2026/10/00077', '1230.00', '2026-10-31'), item('inv-2', 'FV/2026/11/00012', '400.00', '2026-11-30')];
const PROPOSAL: ProposalRow[] = [
  { targetType: 'SALES_INVOICE', targetId: 'inv-1', targetNumber: 'FV/2026/10/00077', amount: '1230.00' },
  { targetType: 'SALES_INVOICE', targetId: 'inv-2', targetNumber: 'FV/2026/11/00012', amount: '270.00' },
];

let calls: Call[] = [];
let posts: Array<() => Response> = [];
let registers: CashRegisterView[] = [];
let proposal: ProposalRow[] = PROPOSAL;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_FINANCE']);
  calls = [];
  posts = [];
  registers = [register()];
  proposal = PROPOSAL;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({ url, method, body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      if (method === 'POST') return posts.length > 0 ? posts.shift()!() : json(404, {});
      if (url.includes('/cash-registers')) return json(200, registers);
      if (url.includes('/allocation-proposal')) return json(200, proposal);
      if (url.includes('/open-items')) return json(200, { content: OPEN_ITEMS, page: 0, size: 100, totalElements: 2, totalPages: 1 });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderDialog(props: Partial<PaymentDialogProps> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <PaymentDialog open onOpenChange={() => undefined} direction='IN' {...props} />
    </QueryClientProvider>
  );
}
const text = () => document.body.textContent?.replace(/\s/g, '') ?? '';
const postsSent = () => calls.filter(c => c.method === 'POST');
const SAVE = /^(Zapisz wpłatę|Zapisz wypłatę|Spróbuj ponownie)$/;
const pick = (method: string) => fireEvent.click(screen.getByRole('radio', { name: method }));
const setAmount = (value: string) => fireEvent.change(screen.getByRole('textbox', { name: 'Kwota' }), { target: { value } });

async function fillTransfer() {
  pick('Przelew');
  fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
  setAmount('500');
  fireEvent.change(screen.getByRole('textbox', { name: 'Tytułem' }), { target: { value: 'Za fakturę' } });
}

describe('PaymentDialog', () => {
  it('fieldsFollowMethod', async () => {
    renderDialog();
    // cash is the default: the register with the open-from hint, no transfer fields
    expect(await screen.findByText(/Okres otwarty od 03\.12\.2026/)).toBeTruthy();
    expect(screen.queryByRole('textbox', { name: 'Numer operacji bankowej' })).toBeNull();
    pick('Przelew');
    expect(screen.getByRole('textbox', { name: 'Numer operacji bankowej' })).toBeTruthy();
    expect(screen.getByRole('checkbox', { name: /podzielona płatność \(MPP\)/i })).toBeTruthy();
    expect(screen.queryByText(/Okres otwarty od/)).toBeNull();
    pick('Karta');
    expect(screen.queryByRole('textbox', { name: 'Numer operacji bankowej' })).toBeNull();
    expect(screen.queryByText(/Okres otwarty od/)).toBeNull();
    expect(screen.getByRole('textbox', { name: 'Kwota' })).toBeTruthy();
  });

  it('autoAllocateFillsRowsFromProposal', async () => {
    renderDialog();
    pick('Przelew');
    fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
    expect(await screen.findByText('FV/2026/10/00077')).toBeTruthy();
    setAmount('1500');
    expect(text()).toContain('Pozostanienierozliczone:1500,00');
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz automatycznie (najstarsze)' }));
    await waitFor(() => expect((screen.getByRole('textbox', { name: 'Kwota do rozliczenia FV/2026/10/00077' }) as HTMLInputElement).value).toBe('1230.00'));
    expect((screen.getByRole('textbox', { name: 'Kwota do rozliczenia FV/2026/11/00012' }) as HTMLInputElement).value).toBe('270.00');
    expect(text()).toContain('Pozostanienierozliczone:0,00');
  });

  it('autoAllocateSaysWhenThereIsNothingToPropose', async () => {
    proposal = [];
    renderDialog();
    pick('Przelew');
    fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
    expect(await screen.findByText('FV/2026/10/00077')).toBeTruthy();
    setAmount('1500');
    expect(screen.queryByTestId('auto-nothing')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz automatycznie (najstarsze)' }));
    const note = await screen.findByTestId('auto-nothing');
    expect(note.textContent).toContain('zaliczkowe');
    // typing into a row clears the note again
    fireEvent.change(screen.getByRole('textbox', { name: 'Kwota do rozliczenia FV/2026/10/00077' }), { target: { value: '100' } });
    expect(screen.queryByTestId('auto-nothing')).toBeNull();
  });

  it('warningsNeedAcknowledgementThenResendWithNewKey', async () => {
    posts = [
      () => json(422, { code: 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED', warnings: ['CASH_LIMIT'] }),
      () => json(201, { id: 'p1', number: 'PB/2026/00003' } satisfies Partial<PaymentView>),
    ];
    const onDone = vi.fn();
    renderDialog({ onDone });
    await fillTransfer();
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    const block = await screen.findByTestId('payment-warnings');
    expect(block.textContent).toContain('limit płatności gotówkowych');
    expect(text()).not.toContain('PAYMENT_WARNINGS_NOT_ACKNOWLEDGED');
    expect(postsSent()).toHaveLength(1);
    expect(postsSent()[0]!.body).not.toHaveProperty('acknowledgedWarnings');
    // the save stays blocked until the warnings are acknowledged
    const save = screen.getByRole('button', { name: SAVE }) as HTMLButtonElement;
    expect(save.disabled).toBe(true);
    fireEvent.click(within(block).getByRole('checkbox', { name: 'Rozumiem, zapisz' }));
    await waitFor(() => expect((screen.getByRole('button', { name: SAVE }) as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await waitFor(() => expect(onDone).toHaveBeenCalled());
    const [first, second] = postsSent();
    expect(second!.body).toEqual({ ...first!.body, acknowledgedWarnings: ['CASH_LIMIT'] });
    expect(second!.headers['Idempotency-Key']).toBeTruthy();
    expect(second!.headers['Idempotency-Key']).not.toBe(first!.headers['Idempotency-Key']);
  });

  it('insufficientFundsShownAtAmountWithBalance', async () => {
    posts = [() => json(409, { code: 'CASH_INSUFFICIENT_FUNDS' })];
    renderDialog({ direction: 'OUT' });
    await screen.findByText(/Okres otwarty od/);
    fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
    setAmount('9000');
    fireEvent.change(screen.getByRole('textbox', { name: 'Tytułem' }), { target: { value: 'Zakup' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz wypłatę' }));
    const field = await screen.findByTestId('amount-error');
    expect(field.textContent).toContain('Za mało gotówki w kasie K1');
    expect(field.textContent?.replace(/\s/g, '')).toContain('2650,00');
    expect(text()).not.toContain('CASH_INSUFFICIENT_FUNDS');
    // a definite answer: the form stays editable
    expect((screen.getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).disabled).toBe(false);
  });

  it('outcomeUnknownLocksFormAndRetriesSameKeyAndBody', async () => {
    posts = [() => json(503, {}), () => json(201, { id: 'p1', number: 'PB/2026/00003' })];
    const onDone = vi.fn();
    renderDialog({ onDone });
    await fillTransfer();
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await waitFor(() => expect(screen.getByTestId('outcome-unknown')).toBeTruthy());
    await waitFor(() => expect((screen.getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).disabled).toBe(true));
    expect((screen.getByRole('textbox', { name: 'Tytułem' }) as HTMLInputElement).disabled).toBe(true);
    expect(screen.queryByRole('button', { name: 'Zapisz wpłatę' })).toBeNull();
    // whatever the form would hold now, the same request goes again
    fireEvent.click(await screen.findByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(onDone).toHaveBeenCalled());
    const [first, second] = postsSent();
    expect(second!.headers['Idempotency-Key']).toBe(first!.headers['Idempotency-Key']);
    expect(second!.body).toEqual(first!.body);
    expect(first!.body).toMatchObject({ direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', amount: '500.00', counterpartyId: 'cp-nadmorski' });
  });

  it('noRawErrorCodeShown', async () => {
    posts = [() => json(409, { code: 'CASH_REGISTER_ARCHIVED' }), () => json(422, { code: 'SOMETHING_NEW_AND_ODD' })];
    renderDialog();
    await fillTransfer();
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    expect(await screen.findByText('Kasa jest zarchiwizowana')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    expect(await screen.findByText('Nie udało się wykonać operacji')).toBeTruthy();
    expect(text()).not.toMatch(/CASH_REGISTER_ARCHIVED|SOMETHING_NEW_AND_ODD/);
  });

  it('validationBlocksTheRequestAndShowsFieldErrors', async () => {
    renderDialog();
    pick('Przelew');
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    expect(await screen.findByText('Podaj kwotę większą od zera, najwyżej z dwoma miejscami po przecinku.')).toBeTruthy();
    expect(screen.getByText('Wybierz kontrahenta.')).toBeTruthy();
    expect(postsSent()).toHaveLength(0);
  });

  it('closedThroughTodayShowsAnInlineMessageAndBlocksTheRequest', async () => {
    registers = [register({ openFrom: '2099-01-01' })];
    renderDialog();
    expect(await screen.findByText(/żadnego dokumentu kasowego nie można datować dzisiaj/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
    setAmount('10');
    fireEvent.change(screen.getByRole('textbox', { name: 'Tytułem' }), { target: { value: 'x' } });
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await new Promise(r => setTimeout(r, 50));
    expect(postsSent()).toHaveLength(0);
  });

  it('subtitleFollowsTheDirection', async () => {
    renderDialog({ direction: 'OUT' });
    expect(screen.getByText('Gotówka: dokument KW (wypłata) w wybranej kasie.')).toBeTruthy();
    cleanup();
    renderDialog({ direction: 'IN' });
    expect(screen.getByText('Gotówka: dokument KP (wpłata) w wybranej kasie.')).toBeTruthy();
  });

  it('warningsBlockTakesTheFocusWhenItAppears', async () => {
    posts = [() => json(422, { code: 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED', warnings: ['CASH_LIMIT'] })];
    renderDialog();
    await fillTransfer();
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await screen.findByTestId('payment-warnings');
    await waitFor(() => expect(document.activeElement?.getAttribute('role')).toBe('checkbox'));
  });

  it('partyNameDoesNotTravelWithACounterparty', async () => {
    posts = [() => json(201, { id: 'p1', number: 'PB/1' })];
    renderDialog();
    pick('Przelew');
    fireEvent.click(screen.getByRole('button', { name: 'Kontrahent' }));
    setAmount('20');
    fireEvent.change(screen.getByRole('textbox', { name: 'Tytułem' }), { target: { value: 'T' } });
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await waitFor(() => expect(postsSent()).toHaveLength(1));
    expect(postsSent()[0]!.body).not.toHaveProperty('partyName');
  });

  it('presetFillsTheFormAndLocksNothingElse', async () => {
    renderDialog({ preset: { method: 'CASH', registerId: 'reg-k1', counterpartyId: 'cp-nadmorski', amount: '123.40' } });
    expect((screen.getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('123.40');
    expect(screen.getByRole('radio', { name: 'Gotówka' }).getAttribute('aria-checked')).toBe('true');
  });

  it('presetRowOutsideTheOpenItemsIsShownKeptByAutoAllocateAndSent', async () => {
    // the refund of an overpaid sales invoice: the invoice is a receivable, the OUT dialog lists payables only
    posts = [() => json(201, { id: 'p1', number: 'KW/1' })];
    renderDialog({
      direction: 'OUT',
      preset: {
        method: 'BANK_TRANSFER', counterpartyId: 'cp-nadmorski', amount: '100.00',
        allocations: [{ targetType: 'SALES_INVOICE', targetId: 'inv-refund', amount: '100.00', label: 'FV/2026/11/00101' }],
      },
    });
    const row = await screen.findByTestId('fixed-row-inv-refund');
    expect(row.textContent).toContain('FV/2026/11/00101');
    expect(row.textContent).toContain('Zwrot');
    expect(row.textContent).toMatch(/100,00/);
    expect(text()).toContain('Pozostanienierozliczone:0,00');
    expect(within(row).queryByRole('textbox')).toBeNull();
    // auto-allocate adds the supplier plan next to it, never replaces it
    setAmount('1600');
    expect(text()).toContain('Pozostanienierozliczone:1500,00');
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz automatycznie (najstarsze)' }));
    await waitFor(() => expect((screen.getByRole('textbox', { name: 'Kwota do rozliczenia FV/2026/10/00077' }) as HTMLInputElement).value).toBe('1230.00'));
    expect(screen.getByTestId('fixed-row-inv-refund')).toBeTruthy();
    // rows above the amount name the cause
    setAmount('100');
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    expect(await screen.findByText(/Suma rozliczeń przekracza kwotę płatności/)).toBeTruthy();
    expect(postsSent()).toHaveLength(0);
    // only the refund row is left: the request carries it and the direction
    for (const n of ['FV/2026/10/00077', 'FV/2026/11/00012']) fireEvent.change(screen.getByRole('textbox', { name: `Kwota do rozliczenia ${n}` }), { target: { value: '' } });
    await waitFor(() => expect(text()).toContain('Pozostanienierozliczone:0,00'));
    fireEvent.click(screen.getByRole('button', { name: SAVE }));
    await waitFor(() => expect(postsSent()).toHaveLength(1));
    expect(postsSent()[0]!.body).toMatchObject({ direction: 'OUT', allocations: [{ targetType: 'SALES_INVOICE', targetId: 'inv-refund', amount: '100.00' }] });
  });
});
