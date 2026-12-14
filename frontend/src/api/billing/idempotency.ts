/**
 * The one `Idempotency-Key` hook of every billing dialog (direct invoices WS-3, cash desk and settlements WS-4):
 * `outcomeUnknown` and `useIdempotencyKey`. Moved here verbatim from `direct-invoices.ts`, which re-exports them.
 */
import * as React from 'react';

import { isApiError, newIdempotencyKey } from '@/api/http';

/**
 * Whether the server's answer for the key is UNKNOWN after a failed request: a network error or timeout, 408, a 5xx
 * (the server stores no result for it and releases the key, but a 5xx from a proxy or a failure after the commit can
 * leave the first request's effects behind) and 409 IDEMPOTENCY_IN_PROGRESS (the first request is still running). In
 * that state the first request may still complete.
 */
export function outcomeUnknown(error: unknown): boolean {
  if (!error) return false;
  if (!isApiError(error)) return true;
  const { status } = error;
  return status === 0 || status >= 500 || status === 408 || (status === 409 && error.code === 'IDEMPOTENCY_IN_PROGRESS');
}

/**
 * The `Idempotency-Key` of one opened dialog and the request sent under it. The state lives in the hook, not in the
 * mutation's current error (react-query clears that when a retry starts):
 * - `send(body)` returns the key and the body to send. While the outcome of the last attempt is unknown it returns the
 *   key AND the body captured at the first send with it, whatever the form holds now.
 * - `failed(error)` is called when a request fails: an unknown outcome ({@link outcomeUnknown}) sets `locked` and
 *   keeps key and body; a definite answer clears the lock and takes a new key for the next request.
 * - `settled()` after a 2xx; `reset()` when a dialog opens (a new key, nothing captured).
 * `locked` stays true until a definite answer or a reset: the dialog disables its fields and offers only "try again".
 */
export function useIdempotencyKey() {
  const state = React.useRef<{ key: string; body: unknown }>({ key: newIdempotencyKey(), body: undefined });
  const [locked, setLocked] = React.useState(false);
  return React.useMemo(
    () => ({
      locked,
      reset() {
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
      send<T>(body: T): { key: string; body: T } {
        if (state.current.body === undefined) state.current.body = body;
        return { key: state.current.key, body: state.current.body as T };
      },
      failed(error: unknown) {
        if (outcomeUnknown(error)) {
          setLocked(true);
          return;
        }
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
      settled() {
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
    }),
    [locked]
  );
}
