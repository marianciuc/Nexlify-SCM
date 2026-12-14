import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { subscriptionFixtures } from '@/api/company';
import { resetAllFixtures } from '@/api/fixture-store';
import { warehouseFixtures } from '@/api/warehouse/warehouses';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { LocationsPanel } from './LocationsPanel';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, className }: { children: React.ReactNode; to: string; className?: string }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
}));

function renderPanel() {
  const warehouse = warehouseFixtures.all()[0]!; // SZC1
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <LocationsPanel warehouse={warehouse} />
    </QueryClientProvider>
  );
}

const zonesTable = () => screen.getByRole('table', { name: 'Strefy magazynu' });
const locationsTable = () => screen.getByRole('table', { name: 'Lokalizacje magazynu' });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

describe('LocationsPanel (SCR-301)', () => {
  it('without BIN_LOCATIONS shows the single default location and a link to /company/subscription, no add buttons', async () => {
    subscriptionFixtures.update(() => true, s => ({ ...s, plan: 'MAGAZYN', features: [] }));
    renderPanel();

    expect(await screen.findByText(/jedną lokalizację domyślną: PRZYJĘCIA/)).toBeTruthy();
    const link = screen.getByRole('link', { name: 'Zobacz plany i subskrypcję' });
    expect(link.getAttribute('href')).toBe('/company/subscription');
    expect(screen.queryByRole('button', { name: 'Dodaj strefę' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Dodaj lokalizację' })).toBeNull();
    expect(screen.queryByRole('table', { name: 'Strefy magazynu' })).toBeNull();
    // only the default location, none of the shelves
    await waitFor(() => expect(within(locationsTable()).getAllByText('PRZYJĘCIA').length).toBeGreaterThan(0));
    expect(within(locationsTable()).queryByText('A-03-1')).toBeNull();
  });

  it('with BIN_LOCATIONS adds a zone and a location; LOCATION_CODE_EXISTS lands on the code field', async () => {
    renderPanel();

    fireEvent.click(await screen.findByRole('button', { name: 'Dodaj strefę' }));
    const zoneDialog = await screen.findByRole('dialog', { name: 'Nowa strefa' });
    fireEvent.change(within(zoneDialog).getByRole('textbox', { name: /^Kod/ }), { target: { value: 'f' } });
    fireEvent.change(within(zoneDialog).getByRole('textbox', { name: /^Nazwa strefy/ }), { target: { value: 'mrożonki' } });
    fireEvent.click(within(zoneDialog).getByRole('button', { name: 'Zapisz' }));
    await waitFor(() => expect(within(zonesTable()).getByText('mrożonki')).toBeTruthy());

    fireEvent.click(screen.getByRole('button', { name: 'Dodaj lokalizację' }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowa lokalizacja' });
    const code = within(dialog).getByRole('textbox', { name: /^Kod/ });
    fireEvent.change(code, { target: { value: 'a-03-1' } }); // already exists in SZC1
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz' }));

    await waitFor(() => expect(code.getAttribute('aria-invalid')).toBe('true'));
    expect(within(dialog).getByText('Kod A-03-1 jest już używany w tym magazynie')).toBeTruthy();
    // a field error, not an operation banner
    expect(within(dialog).queryByText('Kod jest już używany')).toBeNull();

    fireEvent.change(code, { target: { value: 'f-01-1' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz' }));
    await waitFor(() => expect(within(locationsTable()).getByText('F-01-1')).toBeTruthy());
  }, 20_000);
});
