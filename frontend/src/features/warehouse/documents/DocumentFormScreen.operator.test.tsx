import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { DocumentFormScreen } from './DocumentFormScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

/** `GET /documents/{id}` of a PZ draft as an operator gets it: no price, no allocated/unitCost/value, no costs, no document value. */
const OPERATOR_DRAFT = {
  id: 'd1',
  number: null,
  type: 'PZ',
  status: 'DRAFT',
  warehouseCode: 'SZC1',
  supplierName: 'Hurt-Pak',
  date: '2026-12-06',
  lines: [
    {
      id: 'line-1',
      productId: 'p1',
      productName: 'Folia stretch',
      shortName: 'Folia stretch',
      unit: 'szt.',
      batchNo: 'F-1',
      expiresAt: null,
      quantity: 10,
      weightKgPerUnit: 1,
    },
  ],
  createdBy: 'u1',
};

interface Call {
  url: string;
  method: string;
  body: Record<string, unknown> | null;
}
let calls: Call[] = [];
/** When set, `PUT /documents/drafts` answers with this problem instead of storing the draft. */
let draftProblem: { status: number; body: unknown } | null = null;

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  calls = [];
  draftProblem = null;
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'o@example.com', firstName: 'Olek', lastName: 'Operator', companyId: 'c1', roles: ['WAREHOUSE_OPERATOR'] },
  });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const call: Call = {
        url: String(input),
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
      };
      calls.push(call);
      if (call.url.includes('/documents/d1')) return json(200, OPERATOR_DRAFT);
      if (call.url.includes('/documents/drafts') && draftProblem) return json(draftProblem.status, draftProblem.body);
      if (call.url.includes('/documents/drafts')) return json(200, { ...OPERATOR_DRAFT, ...(call.body ?? {}) });
      if (call.url.includes('/documents') && call.method === 'POST') return json(200, { ...OPERATOR_DRAFT, status: 'POSTED', number: 'PZ/SZC1/2026/12/0001' });
      if (call.url.includes('/products/')) return json(404, { code: 'PRODUCT_NOT_FOUND' });
      return json(200, []);
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderScreen() {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <DocumentFormScreen type='PZ' draftId='d1' />
      </QueryClientProvider>
    ),
  });
  const router = createRouter({
    routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/' })]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  });
  render(<RouterProvider router={router} />);
}

describe('a reopened PZ draft for a role without cost rights (WAREHOUSE_OPERATOR)', () => {
  it('can be saved: the lines go out without any price field and costs is null, not []', async () => {
    renderScreen();
    const save = (await screen.findByRole('button', { name: 'Zapisz szkic' })) as HTMLButtonElement;
    expect(save.disabled).toBe(false);
    fireEvent.click(save);
    await waitFor(() => expect(calls.filter(c => c.url.includes('/documents/drafts'))).toHaveLength(1));
    const body = calls.find(c => c.url.includes('/documents/drafts'))!.body!;
    expect(body.id).toBe('d1');
    expect(body.costs).toBeNull();
    const line = (body.lines as Record<string, unknown>[])[0]!;
    expect(line.id).toBe('line-1');
    expect(line.quantity).toBe(10);
    for (const key of ['price', 'enteredPrice', 'allocated', 'unitCost', 'value', 'priceHidden']) {
      expect(Object.keys(line), key).not.toContain(key);
    }
  });

  it('can be posted without typing the prices again, with the same body rules', async () => {
    renderScreen();
    const post = (await screen.findByRole('button', { name: /Zaksięguj|Zatwierdź/ })) as HTMLButtonElement;
    expect(post.disabled).toBe(false);
    fireEvent.click(post);
    fireEvent.click(await screen.findByRole('button', { name: /Zatwierdź i zaksięguj|Zaksięguj dokument|Zatwierdź/, hidden: false }));
    await waitFor(() => expect(calls.some(c => c.method === 'POST' && c.url.endsWith('/documents'))).toBe(true));
    const body = calls.find(c => c.method === 'POST' && c.url.endsWith('/documents'))!.body!;
    expect(body.costs).toBeNull();
    expect(Object.keys((body.lines as Record<string, unknown>[])[0]!)).not.toContain('price');
  });
});

describe('errors of "Zapisz szkic"', () => {
  it('a draft the server rejects for a product outside the order shows the translated banner, not an unhandled rejection', async () => {
    const unhandled = vi.fn();
    process.on('unhandledRejection', unhandled);
    draftProblem = {
      status: 422,
      body: {
        status: 422,
        code: 'TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER',
        detail: 'Folia stretch is not on the sales order ZS/2026/12/0001',
      },
    };
    renderScreen();
    fireEvent.click(await screen.findByRole('button', { name: 'Zapisz szkic' }));
    expect(await screen.findByText('Folia stretch is not on the sales order ZS/2026/12/0001')).toBeTruthy();
    expect(screen.getByText('Dokument zamówienia nie został zapisany')).toBeTruthy();
    await new Promise(resolve => setTimeout(resolve, 50));
    expect(unhandled).not.toHaveBeenCalled();
    process.off('unhandledRejection', unhandled);
  });
});
