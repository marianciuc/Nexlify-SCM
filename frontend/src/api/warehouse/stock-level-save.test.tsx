import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { http } from '@/api/http';

import { isNotifySavedError, useSaveStockLevelMutation } from './queries';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: vi.fn(),
}));

const httpMock = vi.mocked(http);
const calls = () => httpMock.mock.calls.map(([path, init]) => `${init?.method} ${path}`);

function setup() {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } });
  return renderHook(() => useSaveStockLevelMutation(), {
    wrapper: ({ children }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    ),
  }).result;
}

beforeEach(() => {
  httpMock.mockReset();
  httpMock.mockResolvedValue(undefined);
});

describe('useSaveStockLevelMutation (REST order and partial failure)', () => {
  it('only the bounds changed: one call, the bounds endpoint', async () => {
    const result = setup();
    await result.current.mutateAsync({ id: 'lvl-1', min: 10, max: 100, reorderQty: 40 });
    expect(calls()).toEqual(['PUT /api/v1/inventory/stock-levels/lvl-1']);
    expect(httpMock.mock.calls[0]![1]!.body).toEqual({ min: 10, max: 100, reorderQty: 40 });
  });

  it('a forecast origin is sent with the bounds, nothing extra otherwise', async () => {
    const result = setup();
    await result.current.mutateAsync({
      id: 'lvl-1',
      min: 10,
      max: null,
      reorderQty: null,
      source: 'FORECAST',
      forecastRunId: 'run-1',
    });
    expect(httpMock.mock.calls[0]![1]!.body).toEqual({
      min: 10,
      max: null,
      reorderQty: null,
      source: 'FORECAST',
      forecastRunId: 'run-1',
    });
  });

  it('notify changed: two calls, reorder-point first and the bounds last', async () => {
    const result = setup();
    await result.current.mutateAsync({
      id: 'lvl-1',
      min: 10,
      max: null,
      reorderQty: null,
      notify: ['OWN', 'SAL'],
      currentReorderPoint: 5,
    });
    expect(calls()).toEqual([
      'PUT /api/v1/inventory/stock-levels/lvl-1/reorder-point',
      'PUT /api/v1/inventory/stock-levels/lvl-1',
    ]);
    // the notify endpoint keeps the loaded reorder point; the bounds call sets the new one
    expect(httpMock.mock.calls[0]![1]!.body).toEqual({ reorderPoint: 5, notify: ['OWN', 'SAL'] });
    expect(httpMock.mock.calls[1]![1]!.body).toEqual({ min: 10, max: null, reorderQty: null });
  });

  it('a failing bounds call after a saved notify call is reported as a partial save', async () => {
    httpMock.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('boom'));
    const result = setup();
    const error = await result.current
      .mutateAsync({
        id: 'lvl-1',
        min: 10,
        max: 100,
        reorderQty: null,
        notify: ['OWN'],
        currentReorderPoint: 5,
      })
      .catch((e: unknown) => e);
    expect(isNotifySavedError(error)).toBe(true);
    expect(calls()).toHaveLength(2);
  });

  it('a failing first call is not a partial save and the bounds are never sent', async () => {
    httpMock.mockRejectedValueOnce(new Error('403'));
    const result = setup();
    const error = await result.current
      .mutateAsync({ id: 'lvl-1', min: 10, max: 100, reorderQty: null, notify: ['OWN'] })
      .catch((e: unknown) => e);
    expect(isNotifySavedError(error)).toBe(false);
    expect(calls()).toEqual(['PUT /api/v1/inventory/stock-levels/lvl-1/reorder-point']);
  });
});
