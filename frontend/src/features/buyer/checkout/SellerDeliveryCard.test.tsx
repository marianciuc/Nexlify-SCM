import { cleanup, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import type { SellerDeliveryQuote } from '@/api/orders/purchase-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import { TooltipProvider } from '@/components/ui/tooltip';

import { SellerDeliveryCard } from './SellerDeliveryCard';

const quote = (delivery?: SellerDeliveryQuote['delivery']): SellerDeliveryQuote => ({
  quoteId: 'q-1',
  sellerId: '00000000-0000-0000-0000-000000000030',
  sellerName: 'Mega-Trade',
  sellerCity: 'Kraków',
  linesCount: 1,
  vehicle: 'OWN',
  earliestDate: '2026-12-14',
  windows: [
    { id: 'q-1|2026-12-14|8', start: '2026-12-14T07:00:00Z', end: '2026-12-14T11:00:00Z', risk: 'Good', surcharge: '0.00', available: true },
  ],
  defaultWindowId: 'q-1|2026-12-14|8',
  price: '78.48',
  fallback: false,
  validUntil: '2026-12-13T12:00:00Z',
  details: {
    handlingUnits: '1 poz.',
    vehicle: 'OWN',
    route: 'Trasa GraphHopper',
    distanceSource: 'GraphHopper',
    soloCost: '78.48',
    soloSplit: '',
    share: '',
    coefficient: '',
    savings: '0.00',
    savingsPercent: 0,
  },
  ...(delivery ? { delivery } : {}),
});

function renderCard(q: SellerDeliveryQuote) {
  render(
    <TooltipProvider>
      <SellerDeliveryCard quote={q} windowId={q.defaultWindowId} onWindowChange={() => {}} onShowDetails={() => {}} />
    </TooltipProvider>
  );
}

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('SellerDeliveryCard (WS-6 §5.13)', () => {
  it('cartShowsSellerTransportLine', () => {
    renderCard(quote({ mode: 'SELLER', carrierName: 'Mega-Trade' }));
    expect(screen.getByText('Transport sprzedawcy (Mega-Trade)')).toBeTruthy();
    expect(screen.queryByText('Transport Nexlify')).toBeNull();
  });

  it('platformQuoteShowsNexlifyTransport', () => {
    renderCard(quote({ mode: 'PLATFORM', carrierName: null }));
    expect(screen.getByText('Transport Nexlify')).toBeTruthy();
    // a quote without the field (older API, fixtures) is the platform fleet
    cleanup();
    renderCard(quote());
    expect(screen.getByText('Transport Nexlify')).toBeTruthy();
  });
});
