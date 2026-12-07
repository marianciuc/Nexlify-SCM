import { renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';

import { useIdempotencyKey } from './direct-invoices';

const error = (status: number, code = 'X') => new ApiError({ status, code, detail: '' });

describe('useIdempotencyKey', () => {
  const setup = () => renderHook(() => useIdempotencyKey()).result.current;

  it('keepsTheKeyForTheSameBodyUntilTheServerDecides', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    expect(keys.keyFor({ a: 1 }, error(0, 'NETWORK_ERROR'))).toBe(first);
    expect(keys.keyFor({ a: 1 }, error(503))).toBe(first);
    expect(keys.keyFor({ a: 1 }, error(409, 'IDEMPOTENCY_IN_PROGRESS'))).toBe(first);
  });

  it('rotatesAfterADecidedRefusal', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    const second = keys.keyFor({ a: 1 }, error(422));
    expect(second).not.toBe(first);
    expect(keys.keyFor({ a: 1 }, error(503))).toBe(second);
  });

  it('locksWhileTheOutcomeIsUnknownAndNeverRotatesThen', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    for (const failure of [error(0, 'NETWORK_ERROR'), error(408), error(500), error(502), error(503), error(504), error(409, 'IDEMPOTENCY_IN_PROGRESS'), new TypeError('x')]) {
      expect(keys.locked(failure), String(failure)).toBe(true);
      expect(keys.keyFor({ a: 2 }, failure)).toBe(first);
    }
  });

  it('isNotLockedAfterADefiniteAnswer', () => {
    const keys = setup();
    for (const answer of [error(400), error(404), error(409, 'INVOICE_NOTHING_TO_INVOICE'), error(422), error(429)]) expect(keys.locked(answer)).toBe(false);
    expect(keys.locked(null)).toBe(false);
  });

  it('resetGivesANewKeyForANewDialog', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    keys.reset();
    expect(keys.keyFor({ a: 1 })).not.toBe(first);
  });
});
