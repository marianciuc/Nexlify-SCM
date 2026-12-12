import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { CarrierBanner } from './CarrierBanner';

const scope = vi.hoisted(() => ({ data: undefined as unknown }));
vi.mock('@/api/logistics/scope', () => ({ useCarrierScope: () => ({ data: scope.data }) }));

const view = (kind: 'PLATFORM' | 'PARTNER', companyName: string | null) => ({
  kind,
  carrierId: 'c1',
  companyName,
  module: { enabled: true },
  activeVehicles: 2,
  pricePerVehicle: '39.00',
});

beforeAll(async () => {
  await initTestI18n('pl');
});
beforeEach(() => {
  useAuthStore.setState({ userData: null });
});
afterEach(() => {
  cleanup();
  scope.data = undefined;
});

describe('CarrierBanner', () => {
  it('platformText', () => {
    scope.data = view('PLATFORM', null);
    render(<CarrierBanner />);
    expect(screen.getByTestId('carrier-banner').textContent).toBe('Panel logistyki platformy');
  });

  it('partnerTextWithName', () => {
    scope.data = view('PARTNER', 'Mega-Trade Kraków');
    render(<CarrierBanner />);
    expect(screen.getByTestId('carrier-banner').textContent).toBe('Transport własny — Mega-Trade Kraków');
  });

  it('fallsBackToSessionCompanyName', () => {
    scope.data = view('PARTNER', null);
    useAuthStore.setState({ userData: { companyName: 'Mega-Trade sp. z o.o.' } as never });
    render(<CarrierBanner />);
    expect(screen.getByTestId('carrier-banner').textContent).toBe('Transport własny — Mega-Trade sp. z o.o.');
  });

  it('shows nothing while the scope is unknown', () => {
    render(<CarrierBanner />);
    expect(screen.queryByTestId('carrier-banner')).toBeNull();
  });
});
