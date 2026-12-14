import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { OrderParcelView } from '@/api/logistics/courier';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { BuyerParcelsPanel } from './BuyerParcelsPanel';

const http = vi.fn();
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: (...args: unknown[]) => http(...args),
}));

const PARCEL: OrderParcelView = {
  id: 'p1',
  number: 'KUR/2026/12/0009',
  service: 'LOCKER',
  status: 'DELIVERED',
  trackingNumber: 'FAKE123456',
  trackingUrl: null,
  deliveredAt: '2026-12-14T10:00:00Z',
  updatedAt: '2026-12-14T10:00:00Z',
  timeline: [
    { at: '2026-12-13T09:00:00Z', status: 'LABEL_READY', providerStatus: null, note: null },
    { at: '2026-12-14T10:00:00Z', status: 'DELIVERED', providerStatus: null, note: null },
  ],
};

function renderPanel() {
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <BuyerParcelsPanel orderId='ord-1' />
    </QueryClientProvider>
  );
}

beforeAll(() => initTestI18n('pl'));
beforeEach(() => http.mockReset());
afterEach(cleanup);

describe('BuyerParcelsPanel (WS-7)', () => {
  it('showsStatusTrackingAndTimelineWithoutReceiverData', async () => {
    http.mockResolvedValue([PARCEL]);
    renderPanel();
    const panel = await screen.findByTestId('buyer-parcels');
    expect(within(panel).getByRole('heading', { name: 'Przesyłka kurierska' })).toBeTruthy();
    expect(within(panel).getAllByText('Doręczona').length).toBeGreaterThan(0);
    expect(within(panel).getByTestId('buyer-parcel-tracking').textContent).toBe('FAKE123456');
    expect(within(panel).getByTestId('buyer-parcel-timeline')).toBeTruthy();
    expect(within(panel).queryByText(/@/)).toBeNull();
    expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/orders/ord-1');
  });

  it('theTrackingNumberIsALinkWhenTheCarrierGivesOne', async () => {
    http.mockResolvedValue([{ ...PARCEL, trackingUrl: 'https://inpost.pl/sledzenie-przesylek?number=FAKE123456' }]);
    renderPanel();
    const link = await screen.findByTestId('buyer-parcel-tracking');
    expect(link.tagName).toBe('A');
    expect(link.getAttribute('href')).toBe('https://inpost.pl/sledzenie-przesylek?number=FAKE123456');
    expect(link.getAttribute('rel')).toContain('noopener');
  });

  it('isHiddenWhenThereIsNoParcel', async () => {
    http.mockResolvedValue([]);
    const { container } = renderPanel();
    await vi.waitFor(() => expect(http).toHaveBeenCalled());
    expect(container.textContent).toBe('');
  });
});
