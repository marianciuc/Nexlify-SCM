import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '@/api/http';

import { useVehicleTypesQuery, useSaveDepotMutation } from './ops-queries';
import {
  ConstraintViolationError,
  usePlanningPoolQuery,
  usePlanningRunQuery,
  useReorderStopMutation,
} from './planning-queries';

const httpMock = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: httpMock,
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

describe('logistics hooks with fixtures off', () => {
  beforeEach(() => httpMock.mockReset());

  it('reads the planner pool for a date', async () => {
    httpMock.mockResolvedValueOnce([{ id: 's1', number: 'DST/2026/11/0088' }]);
    const { result } = renderHook(() => usePlanningPoolQuery('2026-11-27'), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(httpMock).toHaveBeenCalledWith('/api/v1/logistics/planning/pool', { query: { date: '2026-11-27' } });
    expect(result.current.data).toHaveLength(1);
  });

  it('maps a missing run to null', async () => {
    httpMock.mockRejectedValueOnce(new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'run' }));
    const { result } = renderHook(() => usePlanningRunQuery('9999'), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data).toBeNull();
  });

  it('turns 422 CONSTRAINT_VIOLATION into ConstraintViolationError with the violation', async () => {
    const violation = {
      position: 3,
      company: 'Delikatesy Centrum',
      movedCompany: 'Hotel Radisson',
      beforeCompany: 'Delikatesy Centrum',
      eta: '14:07',
      windowFrom: '10:00',
      windowTo: '12:10',
      lateMin: 117,
    };
    httpMock.mockRejectedValueOnce(
      new ApiError({ status: 422, code: 'CONSTRAINT_VIOLATION', detail: JSON.stringify(violation) })
    );
    const { result } = renderHook(() => useReorderStopMutation(), { wrapper });

    let error: unknown;
    await act(async () => {
      await result.current
        .mutateAsync({ runId: '1188', tripId: 'TR-0421', index: 2, direction: 'down' })
        .catch(e => (error = e));
    });
    expect(error).toBeInstanceOf(ConstraintViolationError);
    expect((error as ConstraintViolationError).violation).toEqual(violation);
  });

  it('uses PUT for an existing depot and POST for a new one, and lists vehicle types', async () => {
    httpMock.mockResolvedValue({});
    const { result } = renderHook(() => useSaveDepotMutation(), { wrapper });
    await act(() => result.current.mutateAsync({ code: 'POZ1', name: 'POZ1 · Poznań', address: 'x', coordinates: '' }));
    await act(() => result.current.mutateAsync({ name: 'GDA1 · Gdańsk', address: 'y', coordinates: '' }));
    expect(httpMock.mock.calls[0]![0]).toBe('/api/v1/logistics/depots/POZ1');
    expect(httpMock.mock.calls[0]![1].method).toBe('PUT');
    expect(httpMock.mock.calls[1]![0]).toBe('/api/v1/logistics/depots');
    expect(httpMock.mock.calls[1]![1].method).toBe('POST');

    httpMock.mockResolvedValueOnce([{ code: 'VAN_3_5T' }]);
    const types = renderHook(() => useVehicleTypesQuery(), { wrapper });
    await waitFor(() => expect(types.result.current.isSuccess).toBe(true));
    expect(httpMock).toHaveBeenLastCalledWith('/api/v1/logistics/vehicle-types');
  });
});
