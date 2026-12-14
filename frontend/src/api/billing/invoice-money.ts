/**
 * Exact arithmetic on the decimal strings of the billing DTOs (whole grosze in a BigInt): totals, differences and
 * comparisons on the screen never go through floats.
 */

/** `'1230.00'` / `'12.5'` / `'-3'` → grosze; `null` for anything that is not a plain decimal with at most 2 places. */
export function toGrosze(value: string | null | undefined): bigint | null {
  if (value === null || value === undefined) return null;
  const m = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(value.trim());
  if (!m) return null;
  const grosze = BigInt(m[2]!) * 100n + BigInt((m[3] ?? '').padEnd(2, '0') || '0');
  return m[1] ? -grosze : grosze;
}

export function fromGrosze(value: bigint): string {
  const negative = value < 0n;
  const abs = negative ? -value : value;
  return `${negative ? '-' : ''}${abs / 100n}.${String(abs % 100n).padStart(2, '0')}`;
}

export const sumMoney = (values: Array<string | null | undefined>): string =>
  fromGrosze(values.reduce<bigint>((sum, v) => sum + (toGrosze(v) ?? 0n), 0n));

/** `a − b` as a decimal string. */
export const subMoney = (a: string, b: string): string => fromGrosze((toGrosze(a) ?? 0n) - (toGrosze(b) ?? 0n));

/** True when `a` is greater than `b`. */
export const moneyGreater = (a: string, b: string): boolean => (toGrosze(a) ?? 0n) > (toGrosze(b) ?? 0n);

/** `a − b` for quantities (base units), without float noise. */
export const subQty = (a: number, b: number): number => Math.round((a - b) * 1_000_000) / 1_000_000;
