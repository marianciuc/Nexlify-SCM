import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { directInvoiceFixtures } from '@/api/billing';
import type { DirectInvoiceView, LineView } from '@/api/billing/direct-invoices-types';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { CorrectionDialog } from './CorrectionDialog';

vi.setConfig({ testTimeout: 20_000 });

const mode = vi.hoisted(() => ({ live: false }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => !mode.live }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  mode.live = false;
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const line = (over: Partial<LineView>): LineView => ({
  id: 'a', lineNo: 1, salesOrderLineId: 'sol-a', sku: 'A-1', name: 'Wkręty', quantity: '5', unit: 'szt', unitPriceNet: '10.0000', vatCode: '23',
  net: '50.00', vat: '11.50', gross: '61.50', beforeQuantity: null, beforeUnitPriceNet: null, beforeVatCode: null, beforeNet: null, correctsLineId: null, ...over,
});

function invoice(over: Partial<DirectInvoiceView> = {}): DirectInvoiceView {
  const base = directInvoiceFixtures.all().find(i => i.id === 'inv-fv-1')!;
  const view = {
    ...base, id: 'inv-test', number: 'FV/2026/12/00007', faKind: 'VAT', advances: [], corrections: [], lines: [line({})],
    totals: [{ vatCode: '23', net: '50.00', vat: '11.50', gross: '61.50' }], net: '50.00', vat: '11.50', gross: '61.50',
    actions: { canCancel: true, canCorrect: true, canRetryKsef: false }, ...over,
  } as DirectInvoiceView;
  directInvoiceFixtures.upsert(view, v => v.id);
  return view;
}

function open(inv: DirectInvoiceView, onCreated = vi.fn()) {
  render(<CorrectionDialog open onOpenChange={() => undefined} invoice={inv} onCreated={onCreated} />, { wrapper });
  return onCreated;
}

const lockedQuantityInput = (name = 'Wkręty') => screen.findByRole('textbox', { name: `Ilość po korekcie: ${name}` }) as Promise<HTMLInputElement>;
/** The input once the dialog has read the invoice (it is disabled until then). */
const quantityInput = async (name = 'Wkręty') => {
  const input = await lockedQuantityInput(name);
  await waitFor(() => expect(input.disabled).toBe(false));
  return input;
};
const SUBMIT = /^(Wystaw korektę|Spróbuj ponownie)$/;
const submit = () => fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
const reasonBox = () => screen.getByRole('textbox', { name: 'Przyczyna korekty' }) as HTMLTextAreaElement;

describe('CorrectionDialog', () => {
  it('prefillsFromProposalAfterStorno', async () => {
    // the seeded invoice has a proposal: 100 -> 90 after a goods-issue storno
    open(directInvoiceFixtures.all().find(i => i.id === 'inv-fv-1')!);
    await waitFor(async () => expect((await quantityInput('Folia stretch 23 µm')).value).toBe('90'));
    expect(screen.getByTestId('correction-proposal')).toBeTruthy();
    expect(reasonBox().value).toBe('Korekta po stornie dokumentu WZ');
    // the preview already shows the difference of the proposal
    expect(screen.getByTestId('preview-total').textContent).toMatch(/−/);
    expect(screen.getByTestId('preview-rate-23').textContent).toMatch(/−/);
  });

  it('reasonRequired', async () => {
    const onCreated = open(invoice());
    fireEvent.change(await quantityInput(), { target: { value: '3' } });
    submit();
    expect(await screen.findByText('Podaj przyczynę korekty.')).toBeTruthy();
    expect(onCreated).not.toHaveBeenCalled();
    expect(directInvoiceFixtures.all().filter(i => i.kind === 'DIRECT_CORRECTION')).toHaveLength(0);

    fireEvent.change(reasonBox(), { target: { value: 'Zwrot dwóch sztuk' } });
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect(onCreated.mock.calls[0]![0]).toMatchObject({ kind: 'DIRECT_CORRECTION', reason: 'Zwrot dwóch sztuk', correctsInvoiceId: 'inv-test' });
  });

  it('previewShowsDifferencePerRate', async () => {
    open(invoice());
    fireEvent.change(await quantityInput(), { target: { value: '3' } });
    const row = await screen.findByTestId('preview-rate-23');
    expect(row.textContent).toMatch(/−20,00/);
    expect(row.textContent).toMatch(/−4,60/);
    expect(row.textContent).toMatch(/−24,60/);
    expect(screen.getByTestId('preview-total').textContent).toMatch(/−24,60/);
    // the net of the line after the correction
    expect(within(screen.getByTestId('correction-row-a')).getByText(/30,00/)).toBeTruthy();
  });

  it('zeroAllSetsEveryQuantityToZero', async () => {
    const onCreated = open(
      invoice({
        lines: [line({}), line({ id: 'b', lineNo: 2, salesOrderLineId: 'sol-b', name: 'Podkładki', sku: 'B-1', quantity: '2', net: '20.00', vat: '4.60', gross: '24.60' })],
        net: '70.00', vat: '16.10', gross: '86.10',
      })
    );
    await quantityInput();
    fireEvent.click(screen.getByRole('button', { name: 'Korekta do zera' }));
    expect((await quantityInput('Wkręty')).value).toBe('0');
    expect((await quantityInput('Podkładki')).value).toBe('0');
    expect(screen.getByTestId('preview-rate-23').textContent).toMatch(/−70,00/);
    fireEvent.change(reasonBox(), { target: { value: 'Faktura wystawiona omyłkowo' } });
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect((onCreated.mock.calls[0]![0] as DirectInvoiceView).lines.map(l => l.quantity)).toEqual(['0', '0']);
  });

  it('quantityAboveCurrentIsBlocked', async () => {
    const onCreated = open(invoice());
    fireEvent.change(await quantityInput(), { target: { value: '6' } });
    expect((await screen.findByTestId('quantity-error-a')).textContent).toBe('Ilość nie może być większa niż obecna.');
    fireEvent.change(reasonBox(), { target: { value: 'Powód' } });
    submit();
    await waitFor(() => expect(screen.getByTestId('quantity-error-a')).toBeTruthy());
    expect(onCreated).not.toHaveBeenCalled();
    expect(directInvoiceFixtures.all().filter(i => i.kind === 'DIRECT_CORRECTION')).toHaveLength(0);
    // a quantity with more than 3 decimals is refused as the server would
    fireEvent.change(await quantityInput(), { target: { value: '1,2345' } });
    expect((await screen.findByTestId('quantity-error-a')).textContent).toMatch(/do 3 miejsc/);
  });

  it('startsFromTheStateAfterEarlierCorrections', async () => {
    // 5 -> 3 pcs already corrected: the dialog shows 3 and refuses 4
    const original = invoice({ corrections: [{ id: 'inv-k1', number: 'FK/2026/12/00001', gross: '-24.60' }] });
    directInvoiceFixtures.upsert(
      {
        ...original, id: 'inv-k1', number: 'FK/2026/12/00001', kind: 'DIRECT_CORRECTION', faKind: 'KOR', correctsInvoiceId: 'inv-test', corrections: [],
        lines: [line({ id: 'r', correctsLineId: 'a', quantity: '3', net: '30.00', vat: '-4.60', beforeQuantity: '5', beforeNet: '50.00' })],
      } as DirectInvoiceView,
      v => v.id
    );
    open(original);
    await waitFor(async () => expect((await quantityInput()).value).toBe('3'));
    fireEvent.change(await quantityInput(), { target: { value: '4' } });
    expect(await screen.findByTestId('quantity-error-a')).toBeTruthy();
    fireEvent.change(await quantityInput(), { target: { value: '1' } });
    expect((await screen.findByTestId('preview-rate-23')).textContent).toMatch(/−20,00/);
  });

  it('anAdvanceKeepsItsVatCodeAndPreviewsTheStoredVat', async () => {
    open(
      invoice({
        kind: 'ADVANCE', faKind: 'ZAL', salesOrderId: 'so-2',
        lines: [line({ id: 'p', salesOrderLineId: null, name: 'Zaliczka 23%', quantity: '1', unitPriceNet: '564.9800', net: '564.98', vat: '129.94', gross: '694.92' })],
      })
    );
    fireEvent.change(await screen.findByRole('textbox', { name: 'Ilość po korekcie: Zaliczka 23%' }), { target: { value: '0' } });
    const row = await screen.findByTestId('preview-rate-23');
    expect(row.textContent).toMatch(/−564,98/);
    expect(row.textContent).toMatch(/−129,94/);
    expect(row.textContent).toMatch(/−694,92/);
    expect(screen.getByRole('combobox', { name: 'Stawka VAT: Zaliczka 23%' }).hasAttribute('disabled')).toBe(true);
  });
});

describe('CorrectionDialog request', () => {
  interface Script {
    /** Answers to the POSTs in order; the last one repeats. */
    posts: Array<() => Response | Promise<Response>>;
    /** The answer to `GET /direct-invoices/{id}` of the invoice under correction. */
    get?: (call: Call) => Response | Promise<Response>;
  }

  function script(inv: DirectInvoiceView, s: Script) {
    mode.live = true;
    const calls: Call[] = [];
    let posts = 0;
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const call: Call = {
          url: String(input),
          method: init?.method ?? 'GET',
          body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
          headers: (init?.headers ?? {}) as Record<string, string>,
        };
        calls.push(call);
        if (call.method === 'POST') {
          const answer = s.posts[Math.min(posts, s.posts.length - 1)]!;
          posts += 1;
          return answer();
        }
        if (call.method === 'GET' && /\/direct-invoices\/[^/]+$/.test(call.url)) {
          if (s.get) return s.get(call);
          if (call.url.endsWith(`/direct-invoices/${inv.id}`)) return json(200, inv);
        }
        return json(404, { code: 'NOT_FOUND' });
      })
    );
    return { calls, sent: () => calls.filter(c => c.method === 'POST') };
  }
  const created = (inv: DirectInvoiceView) => () => json(201, { ...inv, id: 'inv-new', number: 'FK/2026/12/00001', kind: 'DIRECT_CORRECTION', correctsInvoiceId: inv.id });
  const problem = (status: number, code: string) => () => json(status, { status, code, detail: code });
  const settleSubmit = () => waitFor(() => expect((screen.getByRole('button', { name: SUBMIT }) as HTMLButtonElement).disabled).toBe(false));
  const reasonTyped = (text = 'Powód') => fireEvent.change(reasonBox(), { target: { value: text } });
  const change = async (value: string, name = 'Wkręty') => fireEvent.change(await quantityInput(name), { target: { value } });

  it('sendsOnlyChangedFieldsAsTypedAndKeepsTheKeyAfterANetworkError', async () => {
    const inv = invoice();
    let first = true;
    const wire = script(inv, {
      posts: [
        () => {
          if (first) {
            first = false;
            throw new TypeError('Failed to fetch');
          }
          return created(inv)();
        },
      ],
    });
    const onCreated = open(inv);
    await change('2,5');
    fireEvent.change(screen.getByRole('textbox', { name: 'Cena netto po korekcie: Wkręty' }), { target: { value: '9,5' } });
    reasonTyped('  Błąd w cenie  ');
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(1));
    await settleSubmit();
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const sent = wire.sent();
    expect(sent[0]!.url).toContain('/api/v1/billing/direct-invoices/inv-test/corrections');
    expect(sent[0]!.body).toEqual({ reason: 'Błąd w cenie', lines: [{ invoiceLineId: 'a', quantity: '2.5', unitPriceNet: '9.5' }] });
    expect(sent[0]!.headers['Idempotency-Key']).toBeTruthy();
    expect(sent[1]!.headers['Idempotency-Key']).toBe(sent[0]!.headers['Idempotency-Key']);
  });

  it('zeroAllGoesOnTheWireAsReasonAndZeroAllOnly', async () => {
    const inv = invoice();
    const wire = script(inv, { posts: [created(inv)] });
    open(inv);
    await quantityInput();
    fireEvent.click(screen.getByRole('button', { name: 'Korekta do zera' }));
    reasonTyped('Pomyłka');
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(1));
    expect(wire.sent()[0]!.body).toEqual({ reason: 'Pomyłka', zeroAll: true });
  });

  it('anAdvanceCorrectionNamesNoVatCode', async () => {
    const inv = invoice({
      kind: 'ADVANCE', faKind: 'ZAL',
      lines: [line({ id: 'p', salesOrderLineId: null, name: 'Zaliczka 23%', quantity: '1', unitPriceNet: '564.9800', net: '564.98', vat: '129.94', gross: '694.92' })],
    });
    const wire = script(inv, { posts: [created(inv)] });
    open(inv);
    fireEvent.change(await screen.findByRole('textbox', { name: 'Ilość po korekcie: Zaliczka 23%' }), { target: { value: '0' } });
    reasonTyped('Zaliczka nie wpłynęła');
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(1));
    expect(wire.sent()[0]!.body).toEqual({ reason: 'Zaliczka nie wpłynęła', lines: [{ invoiceLineId: 'p', quantity: '0' }] });
  });

  it('aRefusedRequestGetsANewKeyAndShowsThePolishReason', async () => {
    const inv = invoice();
    const wire = script(inv, { posts: [problem(422, 'INVOICE_CORRECTION_EMPTY'), created(inv)] });
    const onCreated = open(inv);
    await change('3');
    reasonTyped();
    submit();
    expect(await screen.findByText('Korekta niczego nie zmienia')).toBeTruthy();
    await settleSubmit();
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const [one, two] = wire.sent();
    expect(one!.headers['Idempotency-Key']).toBeTruthy();
    expect(two!.headers['Idempotency-Key']).not.toBe(one!.headers['Idempotency-Key']);
  });

  it('showsThePolishReasonOfIdempotencyInProgress', async () => {
    const inv = invoice();
    script(inv, { posts: [problem(409, 'IDEMPOTENCY_IN_PROGRESS')] });
    open(inv);
    await change('3');
    reasonTyped();
    submit();
    expect(await screen.findByText('Poprzednie żądanie jeszcze trwa')).toBeTruthy();
  });

  const lockedFields = () => [
    (screen.getByRole('textbox', { name: 'Ilość po korekcie: Wkręty' }) as HTMLInputElement).disabled,
    (screen.getByRole('textbox', { name: 'Cena netto po korekcie: Wkręty' }) as HTMLInputElement).disabled,
    reasonBox().disabled,
    (screen.getByRole('button', { name: 'Korekta do zera' }) as HTMLButtonElement).disabled,
  ];

  it.each([
    ['a network error', () => { throw new TypeError('Failed to fetch'); }],
    ['a 503', problem(503, 'DEPENDENCY_UNAVAILABLE')],
    ['IDEMPOTENCY_IN_PROGRESS', problem(409, 'IDEMPOTENCY_IN_PROGRESS')],
  ])('after %s the fields are locked and "try again" sends the same key and body', async (_name, failure) => {
    const inv = invoice();
    const wire = script(inv, { posts: [failure as () => Response, created(inv)] });
    const onCreated = open(inv);
    await change('3');
    reasonTyped();
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(1));
    expect(await screen.findByTestId('outcome-unknown')).toBeTruthy();
    expect(screen.getByTestId('outcome-unknown').textContent).toMatch(/Sprawdź listę faktur/);
    expect(lockedFields()).toEqual([true, true, true, true]);
    await settleSubmit();
    expect(screen.queryByRole('button', { name: 'Wystaw korektę' })).toBeNull();
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const [one, two] = wire.sent();
    expect(two!.headers['Idempotency-Key']).toBe(one!.headers['Idempotency-Key']);
    expect(two!.body).toEqual(one!.body);
  });

  it('after a 422 the fields stay editable and the next submit has a new key', async () => {
    const inv = invoice();
    const wire = script(inv, { posts: [problem(422, 'INVOICE_CORRECTION_EMPTY'), created(inv)] });
    const onCreated = open(inv);
    await change('3');
    reasonTyped();
    submit();
    await screen.findByText('Korekta niczego nie zmienia');
    expect(screen.queryByTestId('outcome-unknown')).toBeNull();
    expect(lockedFields()).toEqual([false, false, false, false]);
    await change('2');
    await settleSubmit();
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const [one, two] = wire.sent();
    expect(two!.headers['Idempotency-Key']).not.toBe(one!.headers['Idempotency-Key']);
    expect(two!.body).toEqual({ reason: 'Powód', lines: [{ invoiceLineId: 'a', quantity: '2' }] });
  });

  it('opensOnlyAfterTheInvoiceIsReadAgainAndUsesTheFreshState', async () => {
    const inv = invoice();
    let release: () => void = () => undefined;
    const gate = new Promise<void>(resolve => (release = resolve));
    // the server's copy is newer than the card: 4 pcs, not 5
    const fresh = { ...inv, lines: [line({ quantity: '4', net: '40.00', vat: '9.20', gross: '49.20' })] };
    script(inv, { posts: [created(inv)], get: async () => { await gate; return json(200, fresh); } });
    open(inv);
    const input = await lockedQuantityInput();
    expect(input.disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Wystaw korektę' }) as HTMLButtonElement).disabled).toBe(true);
    expect(reasonBox().disabled).toBe(true);
    release();
    expect((await quantityInput()).value).toBe('4');
    await settleSubmit();
  });

  it('aFailedReadShowsARetryAndStaysLocked', async () => {
    const inv = invoice();
    let fail = true;
    script(inv, { posts: [created(inv)], get: () => (fail ? json(500, { status: 500, code: 'INTERNAL', detail: 'x' }) : json(200, inv)) });
    open(inv);
    expect(await screen.findByText('Nie udało się wczytać wcześniejszych korekt tej faktury.')).toBeTruthy();
    expect((screen.getByRole('button', { name: 'Wystaw korektę' }) as HTMLButtonElement).disabled).toBe(true);
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(async () => expect((await quantityInput()).disabled).toBe(false));
    await settleSubmit();
  });

  it('linksQuantityAndPriceErrorsToTheirInputs', async () => {
    open(invoice());
    fireEvent.change(await quantityInput(), { target: { value: '6' } });
    const message = await screen.findByTestId('quantity-error-a');
    expect((await quantityInput()).getAttribute('aria-describedby')).toBe(message.id);
    const price = screen.getByRole('textbox', { name: 'Cena netto po korekcie: Wkręty' });
    fireEvent.change(price, { target: { value: '1,23456' } });
    expect(price.getAttribute('aria-describedby')).toBe((await screen.findByTestId('price-error-a')).id);
  });

  it('anInFlightRetryKeepsTheFieldsLockedAndEveryRetrySendsTheFirstBodyAndKey', async () => {
    const inv = invoice();
    let release: () => void = () => undefined;
    const gate = new Promise<void>(resolve => (release = resolve));
    const wire = script(inv, {
      posts: [
        problem(503, 'DEPENDENCY_UNAVAILABLE'),
        () => { throw new TypeError('Failed to fetch'); },
        () => gate.then(created(inv)),
      ],
    });
    const onCreated = open(inv);
    await change('3');
    reasonTyped();
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(1));
    await screen.findByTestId('outcome-unknown');
    await settleSubmit();
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(2));
    await screen.findByTestId('outcome-unknown');
    await settleSubmit();
    submit();
    await waitFor(() => expect(wire.sent()).toHaveLength(3));
    // the third attempt is in flight: the mutation error is cleared, the lock must not leak
    expect(lockedFields()).toEqual([true, true, true, true]);
    expect(screen.getByTestId('outcome-unknown')).toBeTruthy();
    release();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const [one, two, three] = wire.sent();
    expect(two!.headers['Idempotency-Key']).toBe(one!.headers['Idempotency-Key']);
    expect(three!.headers['Idempotency-Key']).toBe(one!.headers['Idempotency-Key']);
    expect(two!.body).toEqual(one!.body);
    expect(three!.body).toEqual(one!.body);
  });

  it('aBackgroundRefetchKeepsTheLinesAndTheTypedValues', async () => {
    const inv = invoice();
    const wire = script(inv, { posts: [created(inv)] });
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <CorrectionDialog open onOpenChange={() => undefined} invoice={inv} />
      </QueryClientProvider>
    );
    await change('2');
    reasonTyped('Powód');
    const reads = () => wire.calls.filter(c => c.method === 'GET' && /\/direct-invoices\/[^/]+$/.test(c.url)).length;
    const before = reads();
    // the server now answers with another state of the invoice, and the usual background triggers fire
    for (const q of client.getQueryCache().findAll()) {
      const data = q.state.data as DirectInvoiceView | undefined;
      if (data?.id === inv.id) client.setQueryData(q.queryKey, { ...data, lines: [line({ quantity: '4', net: '40.00', vat: '9.20', gross: '49.20' })] });
    }
    window.dispatchEvent(new Event('focus'));
    window.dispatchEvent(new Event('online'));
    await client.invalidateQueries();
    await new Promise(resolve => setTimeout(resolve, 50));
    expect(reads()).toBe(before);
    // nothing moved: same lines, typed values kept, fields still enabled
    const input = await quantityInput();
    expect(input.value).toBe('2');
    expect(reasonBox().value).toBe('Powód');
    expect(reasonBox().disabled).toBe(false);
    expect(within(screen.getByTestId('correction-row-a')).getByText(/20,00/)).toBeTruthy();
    expect(screen.queryByTestId('correction-load-error')).toBeNull();
  });

  it('correctingAnAlreadyCorrectedLineNamesTheOriginalLineAndStartsFromTheCorrectedState', async () => {
    const inv = invoice({ corrections: [{ id: 'inv-k1', number: 'FK/2026/12/00001', gross: '-24.60' }] });
    const correction = {
      ...inv, id: 'inv-k1', number: 'FK/2026/12/00001', kind: 'DIRECT_CORRECTION', faKind: 'KOR', correctsInvoiceId: 'inv-test', corrections: [],
      lines: [line({ id: 'row-1', correctsLineId: 'a', quantity: '3', net: '30.00', vat: '-4.60', beforeQuantity: '5', beforeNet: '50.00' })],
    };
    const wire = script(inv, {
      posts: [created(inv)],
      get: call => json(200, call.url.endsWith('/inv-k1') ? correction : inv),
    });
    const onCreated = open(inv);
    // the line shows the corrected state (3), not the original (5)
    await waitFor(async () => expect((await quantityInput()).value).toBe('3'));
    expect(within(screen.getByTestId('correction-row-a')).getByText(/3\s*szt/)).toBeTruthy();
    await change('1');
    // before = 30.00 (corrected state): 30.00 -> 10.00
    expect((await screen.findByTestId('preview-rate-23')).textContent).toMatch(/\u221220,00/);
    reasonTyped('Druga korekta');
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    // the request names the line of the ORIGINAL invoice, not the row of the first correction
    expect(wire.sent()[0]!.body).toEqual({ reason: 'Druga korekta', lines: [{ invoiceLineId: 'a', quantity: '1' }] });
  });
});
