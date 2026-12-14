import { cleanup, render, screen, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import { SidebarProvider } from '@/components/ui/sidebar';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../features/warehouse/__tests__/dom-polyfills';

import { AppSidebar } from './app-sidebar';

vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useRouterState: ({ select }: { select: (s: { location: { pathname: string; search: object } }) => unknown }) =>
    select({ location: { pathname: '/supplier/inventory/trade/sales-orders', search: {} } }),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...(rest as object)}>
      {children}
    </a>
  ),
}));
vi.mock('@/api/company', () => ({ useMarketEnabled: () => true, useTransportEnabled: () => true, useCouriersEnabled: () => true }));
vi.mock('@/api/warehouse/mixups', () => ({ useNewMixupCount: () => 0 }));
vi.mock('@/components/navigation/WorkspaceSwitcher', () => ({ WorkspaceSwitcher: () => null }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
  window.matchMedia ??= ((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    addListener: () => undefined,
    removeListener: () => undefined,
    dispatchEvent: () => false,
  })) as unknown as typeof window.matchMedia;
});
afterEach(cleanup);

describe('AppSidebar', () => {
  it('lists the trade screens under a labelled group, not as more items of one flat list', () => {
    useAuthStore.setState({
      isAuthenticated: true,
      userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'c1', roles: ['WAREHOUSE_SUPERVISOR'] },
    });
    render(
      <SidebarProvider>
        <AppSidebar workspace='warehouse' />
      </SidebarProvider>
    );
    const group = screen.getByRole('group', { name: 'Sprzedaż i zakupy' });
    const links = within(group).getAllByRole('link');
    expect(links.map(a => a.textContent)).toEqual(
      expect.arrayContaining([expect.stringMatching(/Kontrahenci/), expect.stringMatching(/Zamówienia klientów/), expect.stringMatching(/Raporty/)])
    );
    // the group is a heading of its own and the item of the open screen is marked
    expect(screen.getByText('Sprzedaż i zakupy').id).toBe(group.getAttribute('aria-labelledby'));
    expect(within(group).getByRole('link', { name: /Zamówienia klientów/ }).getAttribute('aria-current')).toBe('page');
    // items outside the group stay where they were
    expect(screen.getAllByRole('link').length).toBeGreaterThan(links.length);
  });
});
