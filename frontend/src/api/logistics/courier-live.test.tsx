import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const http = vi.fn();
const httpDownload = vi.fn();
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: (...args: unknown[]) => http(...args),
  httpDownload: (...args: unknown[]) => httpDownload(...args),
  saveBlob: vi.fn(),
}));

import { downloadCourierLabel, useCourierListQuery, useCourierQuery, useCreateCourierMutation, useOrderParcelsQuery, useSimulateCourierMutation } from './courier';

const wrapper = ({ children }: { children: ReactNode }) => (
  <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{children}</QueryClientProvider>
);

beforeEach(() => {
  http.mockReset();
  httpDownload.mockReset();
});

describe('courier API against the gateway', () => {
  it('listQueryString', async () => {
    http.mockResolvedValue([]);
    renderHook(() => useCourierListQuery({ status: 'LABEL_READY', salesOrderId: 'so-1', limit: 20 }), { wrapper });
    await waitFor(() => expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/shipments?status=LABEL_READY&salesOrderId=so-1&limit=20'));
  });

  it('createPostsTheRequestAsIs', async () => {
    http.mockResolvedValue({ id: 'cr-1' });
    const { result } = renderHook(() => useCreateCourierMutation(), { wrapper });
    const body = {
      sourceType: 'ORDER' as const,
      shipmentId: 'sh-1',
      service: 'LOCKER' as const,
      parcelSize: 'B' as const,
      weightGrams: 1500,
      receiver: { firstName: 'Ewa', lastName: 'Lis', email: 'ewa@example.pl', phone: '600100200' },
      lockerCode: 'KRA010',
    };
    await act(async () => {
      await result.current.mutateAsync(body);
    });
    expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/shipments', { method: 'POST', body });
  });

  it('simulateAndOrderParcelsPaths', async () => {
    http.mockResolvedValue([]);
    const sim = renderHook(() => useSimulateCourierMutation(), { wrapper });
    await act(async () => {
      await sim.result.current.mutateAsync({ id: 'cr 1', status: 'DELIVERED' });
    });
    expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/shipments/cr%201/simulate', { method: 'POST', body: { status: 'DELIVERED' } });
    renderHook(() => useOrderParcelsQuery('ord-1'), { wrapper });
    await waitFor(() => expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/orders/ord-1'));
  });

  it('aParcelIsFetchedByItsEscapedId', async () => {
    http.mockResolvedValue({ id: 'cr-1', status: 'DELIVERED' });
    const { result } = renderHook(() => useCourierQuery('cr-1'), { wrapper });
    await waitFor(() => expect(result.current.data?.status).toBe('DELIVERED'));
    expect(http).toHaveBeenCalledWith('/api/v1/logistics/courier/shipments/cr-1');
  });

  it('labelIsFetchedAsAPdfWithTheAuthenticatedClient', async () => {
    const blob = new Blob(['%PDF-1.4'], { type: 'application/pdf' });
    httpDownload.mockResolvedValue({ blob, fileName: 'etykieta.pdf', headers: new Headers() });
    const file = await downloadCourierLabel('cr-1');
    expect(httpDownload).toHaveBeenCalledWith('/api/v1/logistics/courier/shipments/cr-1/label?format=pdf');
    expect(file).toEqual({ blob, fileName: 'etykieta.pdf' });
  });
});
