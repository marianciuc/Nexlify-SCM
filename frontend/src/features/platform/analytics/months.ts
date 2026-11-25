import { TIME_ZONE, intlLocale } from '@/lib/format';

/** `2026-11` → mid-month Date (no timezone edge at the month boundary). */
const monthDate = (id: string) => new Date(`${id}-15T12:00:00Z`);

/** `2026-11` → `listopad 2026` (`Listopad 2026` with `capitalize`). */
export function formatMonth(id: string, { capitalize = false }: { capitalize?: boolean } = {}): string {
  const text = new Intl.DateTimeFormat(intlLocale(), { month: 'long', year: 'numeric', timeZone: TIME_ZONE }).format(monthDate(id));
  return capitalize ? text.charAt(0).toUpperCase() + text.slice(1) : text;
}

/** `2026-11` → `lis` (chart axis). */
export function formatMonthShort(id: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { month: 'short', timeZone: TIME_ZONE }).format(monthDate(id)).replace(/\.$/, '');
}

/** `2026-11` → `listopad` (month name in sentences, e.g. "GMV listopad"). */
export function formatMonthName(id: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { month: 'long', timeZone: TIME_ZONE }).format(monthDate(id));
}
