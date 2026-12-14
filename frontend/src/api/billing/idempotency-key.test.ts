import { act, renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';

import { outcomeUnknown, useIdempotencyKey } from './direct-invoices';

const error = (status: number, code = 'X') => new ApiError({ status, code, detail: '' });

describe('outcomeUnknown', () => {
  it('isTrueForNetworkTimeoutServerErrorsAndInProgressOnly', () => {
    for (const e of [error(0, 'NETWORK_ERROR'), error(408), error(500), error(502), error(503), error(504), error(409, 'IDEMPOTENCY_IN_PROGRESS'), new TypeError('x')]) {
      expect(outcomeUnknown(e), String(e)).toBe(true);
    }
    for (const e of [error(400), error(404), error(409, 'INVOICE_NOTHING_TO_INVOICE'), error(422), error(429), null]) {
      expect(outcomeUnknown(e), String(e)).toBe(false);
    }
  });
});

describe('useIdempotencyKey', () => {
  const setup = () => renderHook(() => useIdempotencyKey());

  it('twoConsecutiveUnknownFailuresThenARetryResendTheFirstBodyAndKey', () => {
    const { result } = setup();
    const first = result.current.send({ a: 1 });
    act(() => result.current.failed(error(0, 'NETWORK_ERROR')));
    expect(result.current.locked).toBe(true);
    // a retry (form rebuilt with another body) still sends the first body under the first key
    const second = result.current.send({ a: 2 });
    expect(second).toEqual(first);
    act(() => result.current.failed(error(503)));
    expect(result.current.locked).toBe(true);
    expect(result.current.send({ a: 3 })).toEqual(first);
    act(() => result.current.failed(error(409, 'IDEMPOTENCY_IN_PROGRESS')));
    expect(result.current.send({ a: 4 })).toEqual(first);
  });

  it('staysLockedUntilADefiniteAnswer', () => {
    const { result } = setup();
    const first = result.current.send({ a: 1 });
    act(() => result.current.failed(error(503)));
    expect(result.current.locked).toBe(true);
    act(() => result.current.failed(error(422)));
    expect(result.current.locked).toBe(false);
    const next = result.current.send({ a: 2 });
    expect(next.key).not.toBe(first.key);
    expect(next.body).toEqual({ a: 2 });
  });

  it('aDefiniteRefusalAndASuccessGiveTheNextRequestANewKey', () => {
    const { result } = setup();
    const first = result.current.send({ a: 1 });
    act(() => result.current.failed(error(429)));
    const second = result.current.send({ a: 1 });
    expect(second.key).not.toBe(first.key);
    act(() => result.current.settled());
    expect(result.current.send({ a: 1 }).key).not.toBe(second.key);
  });

  it('resetGivesANewKeyAndUnlocks', () => {
    const { result } = setup();
    const first = result.current.send({ a: 1 });
    act(() => result.current.failed(error(503)));
    act(() => result.current.reset());
    expect(result.current.locked).toBe(false);
    expect(result.current.send({ a: 2 })).toEqual({ key: expect.not.stringMatching(first.key), body: { a: 2 } });
  });
});
