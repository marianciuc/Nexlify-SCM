import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn } from '../orders/order-test-utils';

import { InvoicesScreen } from './InvoicesScreen';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

let urls: string[] = [];
beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  urls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      urls.push(String(input));
      return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function pick(facet: RegExp, option: string) {
  fireEvent.keyDown(screen.getByRole('button', { name: facet }), { key: 'Enter' });
  fireEvent.click(await screen.findByRole('menuitemradio', { name: option }));
}

describe('InvoicesScreen request', () => {
  it('sendsThePaymentStatusAndOverdueFilters', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <InvoicesScreen />
      </QueryClientProvider>
    );
    await waitFor(() => expect(urls.length).toBeGreaterThan(0));
    expect(urls[0]).not.toContain('paymentStatus');
    expect(urls[0]).not.toContain('overdue');
    await pick(/^Płatność/, 'Nieopłacone');
    await waitFor(() => expect(urls.some(u => u.includes('paymentStatus=UNPAID')) && !urls.some(u => u.includes('overdue'))).toBe(true));
    await pick(/^Termin/, 'Po terminie');
    await waitFor(() => expect(urls.some(u => u.includes('paymentStatus=UNPAID') && u.includes('overdue=true'))).toBe(true));
  });
});
