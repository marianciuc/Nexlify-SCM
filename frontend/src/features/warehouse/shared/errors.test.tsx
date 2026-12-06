import { renderHook } from '@testing-library/react';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { useWarehouseError } from './errors';

beforeAll(async () => {
  await initTestI18n('pl');
});

describe('useWarehouseError: DOCUMENT_INVALID for a missing price', () => {
  const body = (reason: string) =>
    new ApiError({
      status: 422,
      code: 'DOCUMENT_INVALID',
      detail: 'Price required for line 2',
      errors: [
        { field: 'row', message: '2' },
        { field: 'reason', message: reason },
      ],
    });

  it('names the row when reason is price', () => {
    const toError = renderHook(() => useWarehouseError()).result.current;
    expect(toError(body('price'))?.description).toBe('Pozycja 2: podaj cenę.');
  });

  it('keeps the generic copy for other row violations', () => {
    const toError = renderHook(() => useWarehouseError()).result.current;
    expect(toError(body('quantity'))?.description).toBe('Popraw wiersze oznaczone na czerwono.');
  });
});
