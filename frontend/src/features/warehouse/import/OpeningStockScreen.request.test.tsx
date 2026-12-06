import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { openingKeyOf } from '@/api/warehouse/opening-stock';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { OpeningStockScreen } from './OpeningStockScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children }: { children: React.ReactNode }) => <a href='#'>{children}</a>,
}));

const HEADER = 'sku;name;gtin;unit;vat;group;warehouse;location;quantity;unit_cost;batch_no;expiry';
const CSV = [HEADER, 'A-1;Taśma;;szt.;23;;SZC1;;10;5;;'].join('\n');
const REPORT = {
  valid: true,
  productsToCreate: 1,
  productsExisting: 0,
  stockLines: 1,
  documentNumbers: ['PW/SZC1/2026/12/0001'],
  issues: [],
  truncated: false,
};

interface Call {
  url: string;
  method: string;
  body: Record<string, unknown> | null;
  idempotencyKey: string | null;
}
let calls: Call[] = [];
let handler: (call: Call) => Response | Promise<Response>;

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  calls = [];
  window.localStorage.clear();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: ['WAREHOUSE_SUPERVISOR'] },
  });
  handler = call => {
    if (call.url.includes('/opening-stock/validate')) return json(200, REPORT);
    if (call.url.includes('/opening-stock/apply')) {
      return json(200, { jobId: 'j1', fileName: 'stany.csv', status: 'COMPLETED', createdAt: '2026-12-06T10:00:00Z', report: REPORT });
    }
    return json(200, []);
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      const call: Call = {
        url: String(input),
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        idempotencyKey: headers.get('Idempotency-Key'),
      };
      calls.push(call);
      return handler(call);
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const renderScreen = () =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <OpeningStockScreen />
    </QueryClientProvider>
  );
const pick = (file: File) => fireEvent.change(screen.getByTestId('opening-file'), { target: { files: [file] } });
const callTo = (part: string) => calls.filter(c => c.url.includes(part));

describe('OpeningStockScreen requests (SCR-322)', () => {
  it('sends .csv as text content and .xlsx as contentBase64', async () => {
    renderScreen();
    pick(new File([CSV], 'stany.csv'));
    await waitFor(() => expect(callTo('/opening-stock/validate')).toHaveLength(1));
    const csv = callTo('/opening-stock/validate')[0]!.body!;
    expect(csv.fileName).toBe('stany.csv');
    expect(csv.content).toBe(CSV);
    expect(csv.contentBase64).toBeUndefined();

    pick(new File([new Uint8Array([0x50, 0x4b, 0x03, 0x04])], 'stany.xlsx'));
    await waitFor(() => expect(callTo('/opening-stock/validate')).toHaveLength(2));
    const xlsx = callTo('/opening-stock/validate')[1]!.body!;
    expect(xlsx.fileName).toBe('stany.xlsx');
    expect(xlsx.contentBase64).toBe('UEsDBA==');
    expect(xlsx.content).toBeUndefined();
  });

  it('applies the same file under the same key after a reload (a key from the content, not a random one)', async () => {
    const expected = await openingKeyOf(new File([CSV], 'stany.csv'));
    const keys: unknown[] = [];
    for (let run = 0; run < 2; run += 1) {
      renderScreen();
      pick(new File([CSV], 'stany.csv'));
      const apply = (await screen.findByRole('button', { name: 'Zastosuj' })) as HTMLButtonElement;
      await waitFor(() => expect(apply.disabled).toBe(false));
      fireEvent.click(apply);
      await screen.findByTestId('opening-done');
      const sent = callTo('/opening-stock/apply').at(-1)!;
      keys.push(sent.body!.idempotencyKey, sent.idempotencyKey);
      cleanup(); // "page reload": a new screen, new state
    }
    expect(new Set(keys)).toEqual(new Set([expected]));
    expect(expected).toMatch(/^os-[0-9a-f]{64}$/);
  });

  it('warns before the page is closed while the import is being posted, and not otherwise', async () => {
    let release: () => void = () => undefined;
    const base = handler;
    handler = call =>
      call.url.includes('/opening-stock/apply')
        ? new Promise<Response>(resolve => {
            release = () => resolve(base(call));
          })
        : base(call);
    const add = vi.spyOn(window, 'addEventListener');
    renderScreen();
    expect(add.mock.calls.filter(([type]) => type === 'beforeunload')).toHaveLength(0);
    pick(new File([CSV], 'stany.csv'));
    const apply = (await screen.findByRole('button', { name: 'Zastosuj' })) as HTMLButtonElement;
    await waitFor(() => expect(apply.disabled).toBe(false));
    fireEvent.click(apply);
    await waitFor(() => expect(add.mock.calls.filter(([type]) => type === 'beforeunload')).toHaveLength(1));
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);

    release();
    await screen.findByTestId('opening-done');
    const after = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(after);
    expect(after.defaultPrevented).toBe(false);
    add.mockRestore();
  });

  it('refuses a file over 10 MB before any request', async () => {
    renderScreen();
    const big = new File(['x'], 'stany.csv');
    Object.defineProperty(big, 'size', { value: 10 * 1024 * 1024 + 1 });
    pick(big);
    expect((await screen.findByRole('alert')).textContent).toContain('najwyżej 10 MB');
    expect(callTo('/opening-stock')).toHaveLength(0);
  });

  it('says so when the file cannot be read, instead of an unhandled rejection', async () => {
    renderScreen();
    const broken = new File([CSV], 'stany.csv');
    Object.defineProperty(broken, 'arrayBuffer', { value: () => Promise.reject(new Error('read failed')) });
    pick(broken);
    expect((await screen.findByRole('alert')).textContent).toContain('Nie udało się odczytać pliku');
  });

  it('maps 413 IMPORT_FILE_TOO_LARGE and the gateway 429 to their own messages', async () => {
    handler = call =>
      call.url.includes('/opening-stock/validate')
        ? json(413, { code: 'IMPORT_FILE_TOO_LARGE', detail: 'too large' })
        : json(200, []);
    renderScreen();
    pick(new File([CSV], 'stany.csv'));
    expect(await screen.findByText('Plik jest za duży')).toBeTruthy();
    cleanup();

    handler = call =>
      call.url.includes('/opening-stock/validate') ? json(429, { title: 'Too Many Requests' }) : json(200, []);
    renderScreen();
    pick(new File([CSV], 'stany.csv'));
    expect(await screen.findByText('Za dużo prób importu')).toBeTruthy();
  });

  it('downloads the template as a file named after the format', async () => {
    handler = () => new Response('sku;name', { status: 200, headers: { 'Content-Type': 'text/csv' } });
    URL.createObjectURL = vi.fn(() => 'blob:template');
    URL.revokeObjectURL = vi.fn();
    const downloads: string[] = [];
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloads.push(`${this.download}|${this.href}`);
    });
    renderScreen();
    fireEvent.click(screen.getByRole('button', { name: 'Pobierz CSV' }));
    await waitFor(() => expect(downloads).toEqual(['stany-otwarcia.csv|blob:template']));
    expect(callTo('/opening-stock/template')[0]!.url).toContain('format=csv');
    fireEvent.click(screen.getByRole('button', { name: 'Pobierz XLSX' }));
    await waitFor(() => expect(downloads).toHaveLength(2));
    expect(downloads[1]).toBe('stany-otwarcia.xlsx|blob:template');
    click.mockRestore();
  });

  it('shows the reason when the template download fails', async () => {
    handler = () => json(500, { code: 'INTERNAL', detail: 'boom' });
    renderScreen();
    fireEvent.click(screen.getByRole('button', { name: 'Pobierz CSV' }));
    expect(await screen.findByText('Nie udało się pobrać szablonu. Spróbuj ponownie.')).toBeTruthy();
    expect(document.querySelector('[data-error-code]')).toBeTruthy();
  });

  it('a failed history is an error, not "Nie wykonano jeszcze żadnego importu"', async () => {
    handler = call => (call.url.includes('/api/v1/imports?') ? json(500, { code: 'INTERNAL' }) : json(200, []));
    renderScreen();
    await waitFor(() => expect(document.querySelector('[data-error-code]')).toBeTruthy());
    expect(screen.queryByText('Nie wykonano jeszcze żadnego importu.')).toBeNull();
  });

  it('lists the imports from the backend for a supervisor too, with the display name as it came', async () => {
    handler = call =>
      call.url.includes('/api/v1/imports?')
        ? json(200, [
            { id: 'j9', kind: 'OPENING_STOCK', fileName: 'stany.csv', createdAt: '2026-12-06T10:00:00Z', status: 'COMPLETED', totalRows: 1, created: 1, updated: 0, createdBy: 'Anna Nowak', result: REPORT },
          ])
        : json(200, []);
    renderScreen();
    expect(await screen.findByText('Anna Nowak')).toBeTruthy();
    expect(callTo('/api/v1/imports?')[0]!.url).toContain('limit=200');
    expect(screen.queryByText(/w tej przeglądarce/)).toBeNull();
    expect(window.localStorage.length).toBe(0);
  });
});
