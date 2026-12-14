import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { StockLevel } from '@/api/warehouse';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { StockScreen, STOCK_PAGE_SIZE } from './StockScreen';

const BIG: StockLevel[] = Array.from({ length: 5000 }, (_, i) => ({
  id: `s${i}`,
  productName: `Produkt ${String(i).padStart(4, '0')}`,
  gtin: `590${String(i).padStart(10, '0')}`,
  warehouseCode: i % 2 ? 'WAW1' : 'SZC1',
  onHand: 10,
  reserved: 0,
  blocked: 0,
  inTransit: null,
  reorderPoint: 1,
  notify: [],
  value: '10.00',
  batches: [{ batchNo: `B${i}`, expiresAt: '2027-01-01', location: 'A-1', onHand: 10, blocked: 0 }],
}));

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/api/warehouse', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/warehouse')>()),
  useStockLevelsQuery: () => ({
    data: BIG,
    isLoading: false,
    isError: false,
    refetch: vi.fn(),
  }),
}));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('./FirstRunSteps', () => ({ FirstRunSteps: () => null }));
vi.mock('@/components/overlays/useUrlDialog', () => ({
  useUrlDialog: () => ({ open: false, openDialog: vi.fn(), closeDialog: vi.fn(), onOpenChange: vi.fn() }),
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'c', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

const bodyRows = () => within(screen.getByRole('table', { name: 'Stany magazynowe' })).getAllByRole('row').slice(1);

describe('StockScreen paging (5 000 rows)', () => {
  it('renders one page, pages forward and searches across all rows', async () => {
    render(<StockScreen />, { wrapper });
    await waitFor(() => expect(bodyRows().length).toBeGreaterThan(0));
    expect(bodyRows().length).toBeLessThanOrEqual(STOCK_PAGE_SIZE);
    expect(screen.getAllByText('Produkt 0000').length).toBeGreaterThan(0);
    expect(screen.queryAllByText('Produkt 4999')).toHaveLength(0);

    fireEvent.click(screen.getAllByRole('button', { name: /następn/i })[0]!);
    await waitFor(() => expect(screen.queryAllByText('Produkt 0000')).toHaveLength(0));
    expect(bodyRows().length).toBeLessThanOrEqual(STOCK_PAGE_SIZE);

    fireEvent.change(screen.getByPlaceholderText(/Szukaj/), { target: { value: 'Produkt 4999' } });
    await waitFor(() => expect(screen.getAllByText('Produkt 4999').length).toBeGreaterThan(0));
    expect(bodyRows()).toHaveLength(1);
  }, 30_000);
});
