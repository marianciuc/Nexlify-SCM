import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { mixupFixtures } from '@/api/warehouse/mixups';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { StocktakeMixupPanel } from './StocktakeMixupPanel';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const asRole = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: [role] },
  });

function renderPanel(status: 'COUNTING' | 'POSTED' = 'COUNTING') {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <StocktakeMixupPanel stocktake={{ id: 'st-1', status }} />
    </QueryClientProvider>
  );
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, source: 'STOCKTAKE', stocktakeId: 'st-1' }));
  asRole('WAREHOUSE_SUPERVISOR');
});
afterEach(cleanup);

describe('StocktakeMixupPanel', () => {
  it('shows only the hints of this stocktake and accepts one', async () => {
    renderPanel();
    expect(await screen.findByText('Taśma pakowa 48 mm × 66 m, brązowa')).toBeTruthy();
    expect(screen.queryByText('Folia stretch 23 µm, 500 mm, 2,4 kg')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Przyjmij' }));
    await waitFor(() => expect(mixupFixtures.find(h => h.id === 'hint-1')?.status).toBe('ACCEPTED'));
  });

  it('renders nothing when the stocktake has no hints', async () => {
    mixupFixtures.set([]);
    renderPanel();
    await waitFor(() => expect(screen.queryByRole('list', { name: 'Podpowiedzi przesortów' })).toBeNull());
    expect(screen.queryByText('Przyjmij')).toBeNull();
  });

  it('a posted stocktake shows the hints (decidable=false from the server) without decision buttons', async () => {
    mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, decidable: false }));
    renderPanel('POSTED');
    await screen.findByText('Taśma pakowa 48 mm × 66 m, brązowa');
    expect(screen.queryByRole('button', { name: 'Przyjmij' })).toBeNull();
  });

  it('a hint the server calls not decidable is history: no buttons even for a supervisor', async () => {
    mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, decidable: false }));
    renderPanel();
    await screen.findByText('Taśma pakowa 48 mm × 66 m, brązowa');
    expect(screen.queryByRole('button', { name: 'Przyjmij' })).toBeNull();
  });

  it('an operator cannot decide', async () => {
    asRole('WAREHOUSE_OPERATOR');
    renderPanel();
    await screen.findByText('Taśma pakowa 48 mm × 66 m, brązowa');
    expect(screen.queryByRole('button', { name: 'Przyjmij' })).toBeNull();
  });

  it('a supervisor dismisses a hint', async () => {
    renderPanel();
    await screen.findByText('Taśma pakowa 48 mm × 66 m, brązowa');
    fireEvent.click(screen.getByRole('button', { name: 'Odrzuć' }));
    await waitFor(() => expect(mixupFixtures.find(h => h.id === 'hint-1')?.status).toBe('DISMISSED'));
  });

  it('shows the value difference to a role with cost rights and hides it from an operator', async () => {
    mixupFixtures.update(h => h.id === 'hint-1', h => ({ ...h, valueDiff: '-75.50' }));
    renderPanel();
    expect((await screen.findByText(/różnica wartości/)).textContent).toMatch(/87\s?%.*75,50/);
    cleanup();

    asRole('WAREHOUSE_OPERATOR');
    renderPanel();
    const similarity = await screen.findByText(/Podobieństwo/);
    expect(similarity.textContent).toMatch(/87\s?%/);
    expect(screen.queryByText(/różnica wartości/)).toBeNull();
    expect(screen.queryByText(/75,50/)).toBeNull();
  });
});
