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

  it('rotatesWhenTheBodyDiffersFromTheOneLastSentWithTheKey', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    const second = keys.keyFor({ a: 2 }, error(503));
    expect(second).not.toBe(first);
    expect(keys.keyFor({ a: 2 }, error(503))).toBe(second);
  });

  it('resetGivesANewKeyForANewDialog', () => {
    const keys = setup();
    const first = keys.keyFor({ a: 1 });
    keys.reset();
    expect(keys.keyFor({ a: 1 })).not.toBe(first);
  });
});
