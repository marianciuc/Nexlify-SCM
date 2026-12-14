import * as React from 'react';

import { TIME_ZONE } from '@/lib/format';

const dayKey = new Intl.DateTimeFormat('en-CA', {
  timeZone: TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});

/** Calendar days between two instants in Europe/Warsaw (0 = same day, 1 = tomorrow). */
export function warsawDayDiff(target: Date | string, now: Date = new Date()): number {
  const a = Date.parse(dayKey.format(new Date(target)));
  const b = Date.parse(dayKey.format(now));
  return Math.round((a - b) / 86_400_000);
}

export type CutoffKind = 'today' | 'passed' | 'tomorrow' | 'later';

export interface CutoffInfo {
  kind: CutoffKind;
  /** Milliseconds left until today's cut-off (only for `today`). */
  remainingMs: number;
}

/** Cut-off 14:00 (82 SCR-316): today → countdown, past → "przejdzie na jutro", tomorrow → "jutro". */
export function cutoffInfo(cutoffAt: string, now: Date = new Date()): CutoffInfo {
  const remainingMs = new Date(cutoffAt).getTime() - now.getTime();
  const days = warsawDayDiff(cutoffAt, now);
  if (remainingMs <= 0) return { kind: 'passed', remainingMs: 0 };
  if (days <= 0) return { kind: 'today', remainingMs };
  return { kind: days === 1 ? 'tomorrow' : 'later', remainingMs };
}

/** Re-renders every `intervalMs` (countdowns). */
export function useNow(intervalMs = 1000): Date {
  const [now, setNow] = React.useState(() => new Date());
  React.useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), intervalMs);
    return () => window.clearInterval(id);
  }, [intervalMs]);
  return now;
}
