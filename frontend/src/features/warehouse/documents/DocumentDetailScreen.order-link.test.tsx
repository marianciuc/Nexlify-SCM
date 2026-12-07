import { cleanup, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { createFixtureDocument } from '@/api/trade/orders-common';
import { documentFixtures } from '@/api/warehouse/documents';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { orderWrapper as wrapper } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { DocumentDetailScreen } from './DocumentDetailScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...(rest as object)}>
      {children}
    </a>
  ),
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/overlays/useUrlDialog', () => ({
  useUrlDialog: () => ({ open: false, openDialog: vi.fn(), closeDialog: vi.fn(), onOpenChange: vi.fn() }),
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['WAREHOUSE_SUPERVISOR'] },
  });
});
afterEach(cleanup);

describe('DocumentDetailScreen order link', () => {
  it('links a WZ issued for a sales order back to the order screen', async () => {
    const ref = createFixtureDocument('SALES', { id: 'so-1', number: 'ZS/2026/11/0003', warehouseCode: 'SZC1', counterpartyName: 'Nowak' });
    documentFixtures.update(d => d.id === ref.id, d => ({ ...d, status: 'POSTED', number: 'WZ/SZC1/2026/12/0001' }));
    render(<DocumentDetailScreen docId={ref.id} />, { wrapper });
    const link = await screen.findByRole('link', { name: 'Otwórz zamówienie ZS/2026/11/0003' });
    expect(link.getAttribute('href')).toBe('/supplier/inventory/trade/sales-orders/so-1');
    expect(link.textContent).toBe('ZS/2026/11/0003');
  });

  it('links a PZ received for a purchase order to the purchase order screen, and a plain document has no link', async () => {
    const ref = createFixtureDocument('PURCHASE', { id: 'po-1', number: 'ZD/2026/11/0002', warehouseCode: 'SZC1', counterpartyName: 'Stretch' });
    documentFixtures.update(d => d.id === ref.id, d => ({ ...d, status: 'POSTED', number: 'PZ/SZC1/2026/12/0001' }));
    render(<DocumentDetailScreen docId={ref.id} />, { wrapper });
    expect((await screen.findByRole('link', { name: /Otwórz zamówienie ZD/ })).getAttribute('href')).toBe(
      '/supplier/inventory/trade/purchase-orders/po-1'
    );
    cleanup();

    const plain = documentFixtures.all().find(d => d.type === 'WZ' && !d.salesOrderId)!;
    render(<DocumentDetailScreen docId={plain.id} />, { wrapper });
    await screen.findAllByText(plain.number ?? plain.id);
    expect(screen.queryByRole('link', { name: /Otwórz zamówienie/ })).toBeNull();
  });
});
