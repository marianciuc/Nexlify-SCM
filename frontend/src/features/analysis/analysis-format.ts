import { EMPTY_VALUE, formatMoney, formatNumber } from '@/lib/format';

/**
 * Numbers of the analysis screens (WS-5). Every one goes through `@/lib/format`; the only rules added here are the
 * ones of Review Focus 5: an undefined number (`null`, `NaN`, `±Infinity`) is the dash and never any other text, and
 * "no demand" cover is the infinity symbol. A screen shows the dash together with the reason of the API (`wapeReason`,
 * `maseReason`, …) as a hint — see `Undefined`.
 */
export const DASH = EMPTY_VALUE;
export const INFINITY = '∞';
const NBSP = ' ';

const defined = (n: number | null | undefined): n is number => typeof n === 'number' && Number.isFinite(n);

/** `1 234,5`, `108`: a quantity with up to 2 decimals. */
export const qty = (n: number | null | undefined): string => (defined(n) ? formatNumber(n, { maximumFractionDigits: 2 }) : DASH);

/** `0.1834` → `18 %`. */
export const pct = (fraction: number | null | undefined): string => (defined(fraction) ? `${formatNumber(fraction * 100, { maximumFractionDigits: 0 })}${NBSP}%` : DASH);

/** `1.5` → `×1,50` (purchases against sales). */
export const ratio = (n: number | null | undefined): string => (defined(n) ? `×${formatNumber(n, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}` : DASH);

/** Cover in weeks, number only (the unit comes from the locale): `null` (no demand) and an infinite cover are `∞`. */
export const weeks = (cover: number | null | undefined): string => {
  if (cover === null || cover === undefined || cover === Number.POSITIVE_INFINITY) return INFINITY;
  return defined(cover) ? formatNumber(cover, { maximumFractionDigits: 1 }) : INFINITY;
};

/** `"3525.00"` → `3 525,00 zł`; anything that is not a decimal is the dash. */
export const money = (s: string | null | undefined): string => formatMoney(s);

/** Unit price with 4 decimals: `12,4500 zł`. */
export function unitPrice(s: string | null | undefined): string {
  if (s === null || s === undefined || !Number.isFinite(Number(s))) return DASH;
  return `${formatNumber(s, { minimumFractionDigits: 4, maximumFractionDigits: 4 })}${NBSP}zł`;
}

/** `0.0442` → `+4,42 %`, `-0.1` → `−10,00 %`. */
export function signedPct(fraction: number | null | undefined): string {
  if (!defined(fraction)) return DASH;
  const text = formatNumber(Math.abs(fraction * 100), { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  const sign = fraction > 0 ? '+' : fraction < 0 ? '−' : '';
  return `${sign}${text}${NBSP}%`;
}
