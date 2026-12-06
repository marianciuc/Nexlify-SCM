import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { stockFixtures } from '@/api/warehouse/fixtures';
import { productFixtures } from '@/api/warehouse/products';
import { warehouseFixtures } from '@/api/warehouse/warehouses';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { FirstRunSteps } from './FirstRunSteps';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, className }: { children: React.ReactNode; to: string; className?: string }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
}));

const asRole = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: [role] },
  });

const renderSteps = () =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <FirstRunSteps />
    </QueryClientProvider>
  );

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  asRole('COMPANY_ADMIN');
});
afterEach(cleanup);

describe('FirstRunSteps', () => {
  it('on an empty company marks all three steps as to do and leads to the first one', async () => {
    warehouseFixtures.set([]);
    productFixtures.set([]);
    stockFixtures.set([]);
    renderSteps();
    const block = await screen.findByTestId('first-run-steps');
    const steps = block.querySelectorAll('li');
    expect(steps).toHaveLength(3);
    expect([...steps].map(s => s.getAttribute('data-done'))).toEqual(['false', 'false', 'false']);
    expect(steps[0]!.getAttribute('aria-current')).toBe('step');
    expect(screen.getByRole('link', { name: 'Dodaj magazyn' })).toBeTruthy();
    expect(screen.getByText(/Wykonano 0 z 3 kroków/)).toBeTruthy();
  });

  it('ticks the steps the data already satisfies and offers import only to those who may import', async () => {
    stockFixtures.set([]);
    asRole('WAREHOUSE_OPERATOR');
    renderSteps();
    const block = await screen.findByTestId('first-run-steps');
    expect(block.querySelector('[data-step="warehouse"]')!.getAttribute('data-done')).toBe('true');
    expect(block.querySelector('[data-step="batch"]')!.getAttribute('data-done')).toBe('false');
    expect(screen.queryByRole('link', { name: 'Importuj stany otwarcia' })).toBeNull();
  });

  it('offers the warehouse step to an operator (may write warehouses) but not the product step (supervisor and owner only)', async () => {
    warehouseFixtures.set([]);
    productFixtures.set([]);
    stockFixtures.set([]);
    asRole('WAREHOUSE_OPERATOR');
    renderSteps();
    await screen.findByTestId('first-run-steps');
    expect(screen.getByRole('link', { name: 'Dodaj magazyn' })).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'Dodaj towar' })).toBeNull();
  });

  it('disappears once a warehouse, a product and a batch exist', async () => {
    renderSteps();
    await waitFor(() => expect(screen.queryByTestId('first-run-steps')).toBeNull());
  });
});
