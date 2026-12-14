import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { InvoiceSettingsView, KsefConnectionResult, KsefSettingsView } from '@/api/billing/direct-invoices-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { exemptionErrors, InvoicingSettingsScreen } from './InvoicingSettingsScreen';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const invoiceSettings = (extra: Partial<InvoiceSettingsView> = {}): InvoiceSettingsView => ({
  defaultPaymentMethod: 'PRZELEW',
  exemptionBasisKind: null,
  exemptionBasisText: null,
  bankAccount: 'PL61109010140000071219812874',
  seller: { name: 'Nowak', nip: '5260250274', street: null, postalCode: null, city: null, country: 'PL' },
  version: 2,
  ...extra,
});
const ksef = (extra: Partial<KsefSettingsView> = {}): KsefSettingsView => ({
  enabled: false,
  environment: 'TEST',
  mode: 'test',
  companyNip: '5260250274',
  contextNip: '5260250274',
  sendWithoutNip: false,
  certificateFingerprint: null,
  certificateValidTo: null,
  lastCheckAt: null,
  lastCheckOk: null,
  lastCheckMessage: null,
  version: 3,
  ...extra,
});

let calls: Call[] = [];
let invoiceState: InvoiceSettingsView;
let ksefState: KsefSettingsView;
let put: (call: Call) => Response | undefined;
let testResult: KsefConnectionResult;
const count = (suffix: string, method: string) => calls.filter(c => c.method === method && c.url.endsWith(suffix)).length;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  calls = [];
  invoiceState = invoiceSettings();
  ksefState = ksef();
  put = () => undefined;
  testResult = { ok: true, code: 'OK', message: null, checkedAt: '2026-12-07T08:00:00Z' };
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
      if (call.method === 'PUT') {
        const custom = put(call);
        if (custom) return custom;
        if (call.url.endsWith('/ksef/settings')) {
          ksefState = { ...ksefState, ...(call.body as object), version: ksefState.version + 1 } as KsefSettingsView;
          return json(200, ksefState);
        }
        invoiceState = { ...invoiceState, ...(call.body as object), version: invoiceState.version + 1 } as InvoiceSettingsView;
        return json(200, invoiceState);
      }
      if (call.url.endsWith('/ksef/settings/test')) return json(200, testResult);
      if (call.url.endsWith('/ksef/settings')) return json(200, ksefState);
      if (call.url.endsWith('/invoice-settings')) return json(200, invoiceState);
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderScreen() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <InvoicingSettingsScreen />
    </QueryClientProvider>
  );
}
const ksefForm = async () => within(await screen.findByTestId('ksef-settings-form'));
const saveKsef = (form: ReturnType<typeof within>) => form.getByRole('button', { name: 'Zapisz ustawienia KSeF' });

describe('InvoicingSettingsScreen (SCR-814)', () => {
  it('enableRequiresAcknowledgingSharedTestEnvironment', async () => {
    renderScreen();
    const form = await ksefForm();
    expect(form.queryByRole('checkbox', { name: /Rozumiem/ })).toBeNull();
    expect(form.getByText('Środowisko testowe KSeF jest wspólne dla wszystkich — nie wysyłaj prawdziwych danych')).toBeTruthy();
    fireEvent.click(form.getByRole('switch', { name: 'Włącz KSeF' }));
    const ack = await form.findByRole('checkbox', { name: /Rozumiem/ });
    fireEvent.click(saveKsef(form));
    expect(await form.findByText('Potwierdź, aby włączyć KSeF.')).toBeTruthy();
    expect(count('/ksef/settings', 'PUT')).toBe(0);

    fireEvent.click(ack);
    fireEvent.click(saveKsef(form));
    await waitFor(() => expect(count('/ksef/settings', 'PUT')).toBe(1));
    const body = calls.find(c => c.method === 'PUT')!.body!;
    // the version that was read is sent back; an unchanged context NIP is not sent
    expect(body).toMatchObject({ enabled: true, acknowledgeSharedEnvironment: true, version: 3 });
    expect(body).not.toHaveProperty('contextNip');
    // no key or certificate material in the request
    expect(JSON.stringify(body)).not.toMatch(/BEGIN|PRIVATE|certificate/i);
  });

  it('environmentIsReadOnlyTest', async () => {
    renderScreen();
    const env = (await screen.findByTestId('ksef-environment')) as HTMLInputElement;
    expect(env.value).toBe('TEST');
    expect(env.readOnly).toBe(true);
    fireEvent.change(env, { target: { value: 'PROD' } });
    expect(env.value).toBe('TEST');
  });

  it('testConnectionShowsResult', async () => {
    ksefState = ksef({ enabled: true, certificateFingerprint: '0123456789ABCDEF'.repeat(4), certificateValidTo: '2028-12-07T00:00:00Z' });
    renderScreen();
    const form = await ksefForm();
    expect(form.getByTestId('ksef-fingerprint').textContent).toBe('0123456789ABCDEF'.repeat(4));
    fireEvent.click(form.getByRole('button', { name: 'Sprawdź połączenie' }));
    const ok = await form.findByTestId('ksef-test-result');
    expect(ok.getAttribute('data-ok')).toBe('true');
    expect(within(ok).getByText('Połączenie z KSeF działa')).toBeTruthy();
    expect(count('/ksef/settings/test', 'POST')).toBe(1);

    testResult = { ok: false, code: 'KSEF_UNAUTHORIZED', message: 'raw server text', checkedAt: '2026-12-07T08:05:00Z' };
    fireEvent.click(form.getByRole('button', { name: 'Sprawdź połączenie' }));
    await waitFor(() => expect(form.getByTestId('ksef-test-result').getAttribute('data-ok')).toBe('false'));
    const failed = form.getByTestId('ksef-test-result');
    expect(within(failed).getByText('Nie udało się połączyć z KSeF')).toBeTruthy();
    // a readable Polish sentence, not the raw code
    expect(within(failed).getByText(/KSeF odrzucił logowanie firmy/)).toBeTruthy();
    expect(failed.textContent).not.toContain('KSEF_UNAUTHORIZED');

    // a code without copy: the generic Polish sentence, not the server's text
    testResult = { ok: false, code: 'KSEF_SOMETHING_NEW', message: 'raw server text', checkedAt: '2026-12-07T08:06:00Z' };
    fireEvent.click(form.getByRole('button', { name: 'Sprawdź połączenie' }));
    await waitFor(() => expect(form.getByTestId('ksef-test-result').textContent).toContain('KSeF odrzucił fakturę.'));
    expect(form.getByTestId('ksef-test-result').textContent).not.toContain('raw server text');
  });

  it('financeSeesKsefReadOnly', async () => {
    signIn(['COMPANY_FINANCE']);
    ksefState = ksef({ enabled: true });
    renderScreen();
    const form = await ksefForm();
    expect(form.getByText('Ustawienia KSeF zmienia tylko administrator firmy.')).toBeTruthy();
    expect(form.queryByRole('button', { name: 'Zapisz ustawienia KSeF' })).toBeNull();
    expect(form.queryByRole('button', { name: 'Sprawdź połączenie' })).toBeNull();
    expect(form.getByRole('switch', { name: 'Włącz KSeF' }).hasAttribute('disabled')).toBe(true);
    // finance still edits the invoice settings
    expect(screen.getByRole('button', { name: 'Zapisz ustawienia faktur' })).toBeTruthy();
  });

  it('exemptionKindNeedsText', async () => {
    expect(exemptionErrors('USTAWA', '  ')).toEqual({ text: 'textRequired' });
    expect(exemptionErrors('NONE', 'art. 43')).toEqual({ kind: 'kindRequired' });
    expect(exemptionErrors('USTAWA', 'x'.repeat(257))).toEqual({ text: 'textTooLong' });
    expect(exemptionErrors('USTAWA', 'art. 43 ust. 1')).toEqual({});
    expect(exemptionErrors('NONE', '')).toEqual({});

    renderScreen();
    const form = within(await screen.findByTestId('invoice-settings-form'));
    fireEvent.change(form.getByRole('textbox', { name: 'Treść podstawy zwolnienia' }), { target: { value: 'art. 43 ust. 1' } });
    fireEvent.click(form.getByRole('button', { name: 'Zapisz ustawienia faktur' }));
    expect(await form.findByText('Wybierz rodzaj podstawy zwolnienia.')).toBeTruthy();
    expect(count('/invoice-settings', 'PUT')).toBe(0);

    // the other way round, through the UI: a kind picked without a text
    fireEvent.change(form.getByRole('textbox', { name: 'Treść podstawy zwolnienia' }), { target: { value: '' } });
    fireEvent.click(form.getByRole('combobox', { name: 'Podstawa zwolnienia z VAT' }));
    fireEvent.click(await screen.findByRole('option', { name: 'Przepis ustawy' }));
    fireEvent.click(form.getByRole('button', { name: 'Zapisz ustawienia faktur' }));
    expect(await form.findByText('Podaj treść podstawy zwolnienia.')).toBeTruthy();
    expect(count('/invoice-settings', 'PUT')).toBe(0);
    fireEvent.change(form.getByRole('textbox', { name: 'Treść podstawy zwolnienia' }), { target: { value: 'art. 43 ust. 1' } });
    fireEvent.click(form.getByRole('button', { name: 'Zapisz ustawienia faktur' }));
    await waitFor(() => expect(count('/invoice-settings', 'PUT')).toBe(1));
    expect(calls.find(c => c.method === 'PUT')!.body).toMatchObject({ exemptionBasisKind: 'USTAWA', exemptionBasisText: 'art. 43 ust. 1' });
  });

  it('saves the invoice settings with the version that was read', async () => {
    invoiceState = invoiceSettings({ exemptionBasisKind: 'USTAWA', exemptionBasisText: 'art. 43' });
    renderScreen();
    const form = within(await screen.findByTestId('invoice-settings-form'));
    fireEvent.change(form.getByRole('textbox', { name: 'Treść podstawy zwolnienia' }), { target: { value: '  art. 43 ust. 1 ' } });
    fireEvent.click(form.getByRole('button', { name: 'Zapisz ustawienia faktur' }));
    await waitFor(() => expect(count('/invoice-settings', 'PUT')).toBe(1));
    expect(calls.find(c => c.method === 'PUT')!.body).toEqual({
      defaultPaymentMethod: 'PRZELEW',
      exemptionBasisKind: 'USTAWA',
      exemptionBasisText: 'art. 43 ust. 1',
      version: 2,
    });
  });

  it('an invoice-settings 409 CONCURRENT_UPDATE asks to reload and refetches, the form takes the new version', async () => {
    invoiceState = invoiceSettings({ exemptionBasisKind: 'USTAWA', exemptionBasisText: 'art. 43' });
    renderScreen();
    const form = within(await screen.findByTestId('invoice-settings-form'));
    const before = count('/invoice-settings', 'GET');
    put = () => {
      // someone else saved meanwhile
      invoiceState = invoiceSettings({ exemptionBasisKind: 'INNA', exemptionBasisText: 'inna podstawa', version: 3 });
      return json(409, { code: 'CONCURRENT_UPDATE', detail: 'x' });
    };
    fireEvent.click(form.getByRole('button', { name: 'Zapisz ustawienia faktur' }));
    expect(await screen.findByTestId('conflict-notice')).toBeTruthy();
    await waitFor(() => expect(count('/invoice-settings', 'GET')).toBeGreaterThan(before));
    await waitFor(() =>
      expect((within(screen.getByTestId('invoice-settings-form')).getByRole('textbox', { name: 'Treść podstawy zwolnienia' }) as HTMLInputElement).value).toBe('inna podstawa')
    );
  });

  it('a KSeF 409 CONCURRENT_UPDATE shows the reload notice and refetches', async () => {
    renderScreen();
    const form = await ksefForm();
    const before = count('/ksef/settings', 'GET');
    put = () => json(409, { code: 'CONCURRENT_UPDATE', detail: 'x' });
    fireEvent.click(form.getByRole('switch', { name: 'Włącz KSeF' }));
    fireEvent.click(await form.findByRole('checkbox', { name: /Rozumiem/ }));
    fireEvent.click(saveKsef(form));
    expect(await screen.findByTestId('conflict-notice')).toBeTruthy();
    expect(screen.getByText(/Ustawienia zmienił ktoś inny/)).toBeTruthy();
    await waitFor(() => expect(count('/ksef/settings', 'GET')).toBeGreaterThan(before));

    // the next save that goes through clears the notice
    put = () => undefined;
    fireEvent.click(saveKsef(await ksefForm()));
    await waitFor(() => expect(screen.queryByTestId('conflict-notice')).toBeNull());
  });
});
