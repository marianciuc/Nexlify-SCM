import * as React from 'react';
import { create } from 'zustand';

/**
 * A partner may start a planning run at most every 2 minutes (409 PLANNING_RUN_TOO_SOON with `nextAllowedAt`). The
 * answer is remembered here so that every "Zaplanuj" button stays disabled, with a hint, until that moment.
 */
interface CooldownState {
  /** Epoch ms of `nextAllowedAt`, null when no run is held back. */
  until: number | null;
  block: (nextAllowedAt: string) => void;
  clear: () => void;
}

export const useRunCooldownStore = create<CooldownState>(set => ({
  until: null,
  block: nextAllowedAt => {
    const until = new Date(nextAllowedAt).getTime();
    if (!Number.isNaN(until)) set({ until });
  },
  clear: () => set({ until: null }),
}));

/** `{ blocked, until }`: re-renders when the hold-back ends. `until` is an ISO instant for the hint. */
export function useRunCooldown(): { blocked: boolean; until: string | null } {
  const until = useRunCooldownStore(state => state.until);
  const clear = useRunCooldownStore(state => state.clear);
  const [, tick] = React.useReducer((n: number) => n + 1, 0);
  React.useEffect(() => {
    if (until === null) return;
    const left = until - Date.now();
    if (left <= 0) {
      clear();
      return;
    }
    const id = window.setTimeout(() => {
      clear();
      tick();
    }, left);
    return () => window.clearTimeout(id);
  }, [until, clear]);
  const blocked = until !== null && until > Date.now();
  return { blocked, until: blocked ? new Date(until).toISOString() : null };
}
