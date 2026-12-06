import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { mixupFixtures } from '@/api/warehouse/mixups';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { MixupsScreen } from './MixupsScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, className }: { children: React.ReactNode; className?: string }) => (
    <a href='#' className={className}>
      {children}
    </a>
  ),
  useNavigate: () => vi.fn(),
}));

const asRole = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: [role] },
  });

function renderScreen() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MixupsScreen />
    </QueryClientProvider>
  );
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  asRole('WAREHOUSE_SUPERVISOR');
});
afterEach(cleanup);

describe('MixupsScreen (SCR-323)', () => {
  it('lists the new hints with both products and the source', async () => {
    renderScreen();
    expect((await screen.findAllByText('Taśma pakowa 48 mm × 66 m, brązowa')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('Taśma pakowa 48 mm × 66 m, przezroczysta').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Powtarzająca się para').length).toBeGreaterThan(0);
  });

  it('a supervisor dismisses a hint; the decision shows who and when', async () => {
    renderScreen();
    const cells = await screen.findAllByText('Folia stretch 23 µm, 500 mm, 2,4 kg');
    const row = cells.map(c => c.closest('tr')).find(Boolean)!;
    fireEvent.click(within(row).getByRole('button', { name: 'Odrzuć' }));
    await waitFor(() => expect(mixupFixtures.find(h => h.id === 'hint-2')?.status).toBe('DISMISSED'));
    // the NEW filter no longer lists it
    await waitFor(() => expect(screen.queryByText('Folia stretch 23 µm, 500 mm, 2,4 kg')).toBeNull());
  });

  it('an operator reads the hints but gets no decision buttons', async () => {
    asRole('WAREHOUSE_OPERATOR');
    renderScreen();
    await screen.findAllByText('Taśma pakowa 48 mm × 66 m, brązowa');
    expect(screen.queryByRole('button', { name: 'Odrzuć' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Przyjmij' })).toBeNull();
    expect(screen.getByText(/kierownik magazynu albo księgowość/)).toBeTruthy();
  });

  it('shows the quantities and the similarity of each pair', async () => {
    renderScreen();
    const cells = await screen.findAllByText('Taśma pakowa 48 mm × 66 m, brązowa');
    const row = cells.map(c => c.closest('tr')).find(Boolean)!;
    expect(within(row).getAllByText('−4').length).toBeGreaterThan(0);
    expect(within(row).getAllByText('+4').length).toBeGreaterThan(0);
    expect(within(row).getAllByText(/87\s?%/).length).toBeGreaterThan(0);
    const second = (await screen.findAllByText('Folia stretch 23 µm, 500 mm, 2,4 kg')).map(c => c.closest('tr')).find(Boolean)!;
    expect(within(second).getAllByText('−12').length).toBeGreaterThan(0);
    expect(within(second).getAllByText('+30').length).toBeGreaterThan(0);
    expect(within(second).getAllByText(/66\s?%/).length).toBeGreaterThan(0);
  });

  it('"Utwórz inwentaryzację" opens NewStocktakeDialog with both products of the pair named', async () => {
    renderScreen();
    const cells = await screen.findAllByText('Taśma pakowa 48 mm × 66 m, brązowa');
    const row = cells.map(c => c.closest('tr')).find(Boolean)!;
    fireEvent.click(within(row).getByRole('button', { name: 'Utwórz inwentaryzację' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('Nowa inwentaryzacja')).toBeTruthy();
    expect(
      within(dialog).getByText(
        'Do sprawdzenia: Taśma pakowa 48 mm × 66 m, brązowa · Taśma pakowa 48 mm × 66 m, przezroczysta'
      )
    ).toBeTruthy();
  });

  it('the value difference is a cost figure: a supervisor sees the column, an operator does not', async () => {
    renderScreen();
    await screen.findAllByText('Folia stretch 23 µm, 500 mm, 2,4 kg');
    expect(screen.getAllByText('Różnica wartości').length).toBeGreaterThan(0);
    expect(screen.getAllByText(/75,50/).length).toBeGreaterThan(0);
    cleanup();

    asRole('WAREHOUSE_OPERATOR');
    renderScreen();
    await screen.findAllByText('Folia stretch 23 µm, 500 mm, 2,4 kg');
    expect(screen.queryByText('Różnica wartości')).toBeNull();
    expect(screen.queryByText(/75,50/)).toBeNull();
  });

  it('the Źródło column tells the same pair from different stocktakes apart: source, number as a link, warehouse, date', async () => {
    mixupFixtures.set([
      ...mixupFixtures.all().filter(h => h.id === 'hint-1'),
    ]);
    mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, source: 'STOCKTAKE', stocktakeId: 'st-1', stocktakeNumber: 'INW/SZC1/2026/12/0003', stocktakeStartedAt: '2026-12-03T08:00:00Z' }));
    mixupFixtures.upsert(
      { ...mixupFixtures.find(h => h.id === 'hint-1')!, id: 'hint-3', stocktakeId: 'st-2', stocktakeNumber: 'INW/SZC1/2026/12/0004', stocktakeStartedAt: '2026-12-05T08:00:00Z' },
      h => h.id
    );
    renderScreen();
    await screen.findAllByText('INW/SZC1/2026/12/0003');
    const sources = screen.getAllByTestId('mixup-source').map(c => c.textContent ?? '');
    expect(new Set(sources).size).toBe(2); // the list is rendered twice (table and stacked), one entry per hint each
    expect(sources.some(c => c.includes('Inwentaryzacja') && c.includes('INW/SZC1/2026/12/0003') && c.includes('SZC1') && /2026/.test(c))).toBe(true);
    expect(sources.some(c => c.includes('INW/SZC1/2026/12/0004'))).toBe(true);
    expect(screen.getAllByRole('link', { name: 'INW/SZC1/2026/12/0004' }).length).toBeGreaterThan(0);
  });

  it('a movement-rule hint shows its source, warehouse and created date, and no stocktake link', async () => {
    renderScreen();
    const cells = await screen.findAllByText('Folia stretch 23 µm, 500 mm, 2,4 kg');
    const row = cells.map(c => c.closest('tr')).find(Boolean)!;
    const source = within(row).getByTestId('mixup-source');
    expect(source.textContent).toContain('Odmowa wydania');
    expect(source.textContent).toContain('SZC1');
    expect(source.textContent).toMatch(/2026/);
    expect(within(source).queryByRole('link')).toBeNull();
  });

  it('the status cell wraps who and when under the chip and the row actions stay in the row', async () => {
    mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, status: 'ACCEPTED', decidedBy: 'SYSTEM', decidedAt: '2026-12-06T10:00:00Z' }));
    renderScreen();
    fireEvent.keyDown(screen.getAllByRole('button', { name: /Status/ })[0]!, { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemradio', { name: 'Przyjęta' }));
    const cells = await screen.findAllByTestId('mixup-status-cell');
    const cell = cells[0]!;
    const caption = cell.lastElementChild as HTMLElement;
    expect(caption.textContent).toMatch(/Przyjęta przez/);
    // wraps (no nowrap/truncate) and the cell is capped so it never pushes past the table edge
    expect(caption.className).toMatch(/whitespace-normal/);
    expect(caption.className).not.toMatch(/truncate|nowrap/);
    expect(cell.className).toMatch(/max-w-56/);
    expect(cell.closest('tr')).toBeTruthy();
  });
});
