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
  net: '50.00', vat: '11.50', gross: '61.50', beforeQuantity: null, beforeUnitPriceNet: null, beforeVatCode: null, beforeNet: null, ...over,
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

const quantityInput = (name = 'Wkręty') => screen.findByRole('textbox', { name: `Ilość po korekcie: ${name}` }) as Promise<HTMLInputElement>;
const submit = () => fireEvent.click(screen.getByRole('button', { name: 'Wystaw korektę' }));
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
        lines: [line({ id: 'r', quantity: '3', net: '30.00', vat: '-4.60', beforeQuantity: '5', beforeNet: '50.00' })],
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
  it('sendsOnlyChangedFieldsAsTypedAndKeepsTheKeyAfterANetworkError', async () => {
    mode.live = true;
    const calls: Call[] = [];
    let posts = 0;
    const created = { ...invoice(), id: 'inv-new', number: 'FK/2026/12/00001', kind: 'DIRECT_CORRECTION', correctsInvoiceId: 'inv-test' };
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        calls.push({
          url: String(input), method: init?.method ?? 'GET',
          body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
          headers: (init?.headers ?? {}) as Record<string, string>,
        });
        if ((init?.method ?? 'GET') === 'POST') {
          posts += 1;
          if (posts === 1) throw new TypeError('Failed to fetch');
          return json(201, created);
        }
        return json(404, { code: 'NOT_FOUND' });
      })
    );
    const onCreated = open(invoice());
    const input = await quantityInput();
    fireEvent.change(input, { target: { value: '2,5' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'Cena netto po korekcie: Wkręty' }), { target: { value: '9,5' } });
    fireEvent.change(reasonBox(), { target: { value: '  Błąd w cenie  ' } });
    submit();
    await waitFor(() => expect(posts).toBe(1));
    // network error: the same action may be sent again with the same key
    await waitFor(() => expect((screen.getByRole('button', { name: 'Wystaw korektę' }) as HTMLButtonElement).disabled).toBe(false));
    submit();
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const sent = calls.filter(c => c.method === 'POST');
    expect(sent).toHaveLength(2);
    expect(sent[0]!.url).toContain('/api/v1/billing/direct-invoices/inv-test/corrections');
    expect(sent[0]!.body).toEqual({ reason: 'Błąd w cenie', lines: [{ invoiceLineId: 'a', quantity: '2.5', unitPriceNet: '9.5' }] });
    expect(sent[0]!.headers['Idempotency-Key']).toBeTruthy();
    expect(sent[1]!.headers['Idempotency-Key']).toBe(sent[0]!.headers['Idempotency-Key']);
  });
});
