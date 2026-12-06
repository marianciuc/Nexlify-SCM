import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { StocktakeMixupPanel } from './StocktakeMixupPanel';

vi.mock('@/api/warehouse/mixups', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/warehouse/mixups')>()),
  useStocktakeMixupHintsQuery: () => ({
    isLoading: false,
    isError: true,
    data: undefined,
    error: new ApiError({ status: 500, code: 'INTERNAL', detail: 'boom' }),
  }),
}));

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('StocktakeMixupPanel when the hints cannot be loaded', () => {
  it('shows an error instead of silently rendering nothing', () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StocktakeMixupPanel stocktake={{ id: 'st-1', status: 'COUNTING' }} />
      </QueryClientProvider>
    );
    expect(document.querySelector('[data-error-code]')).toBeTruthy();
    expect(screen.getByText('Przesorty')).toBeTruthy();
  });
});
