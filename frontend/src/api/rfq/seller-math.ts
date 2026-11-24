import type { BidLinePayload, CounterLine, CounterLineAnswer } from './seller-types';

/** Decimal string → integer grosze (prices have at most 2 decimals; costs up to 3 are rounded). */
export const toCents = (value: string | number | null | undefined): number => {
  const n = typeof value === 'number' ? value : Number(String(value ?? '0').replace(',', '.'));
  return Number.isFinite(n) ? Math.round(n * 100) : 0;
};

export const fromCents = (cents: number): string => (cents / 100).toFixed(2);

/** Parse user input ("2,45") into a decimal string, or null when it is not a number. */
export function parseDecimalInput(value: string): string | null {
  const normalized = value.replace(/\s+/g, '').replace(',', '.');
  if (!/^\d+(\.\d{1,2})?$/.test(normalized)) return null;
  return Number(normalized).toFixed(2);
}

export function bidLinesValue(lines: Pick<BidLinePayload, 'unitPrice' | 'quantity' | 'skipped' | 'substitute'>[]): string {
  const cents = lines.reduce((sum, line) => {
    if (line.skipped) return sum;
    const price = line.substitute ? line.substitute.unitPrice : line.unitPrice;
    return sum + toCents(price) * line.quantity;
  }, 0);
  return fromCents(cents);
}

/** Price the seller ends up with for a counter line. */
export function counterFinalPrice(line: CounterLine, answer: CounterLineAnswer | undefined): string | null {
  if (!answer || answer.answer === 'ACCEPT') return line.buyerPrice;
  if (answer.answer === 'REJECT') return line.myPrice;
  return answer.newPrice ?? null;
}

export function marginPct(price: string | number, cost: string | number): number {
  const p = Number(price);
  if (!p) return 0;
  return Math.round(((p - Number(cost)) / p) * 1000) / 10;
}

export function counterInRange(line: CounterLine, price: string | null | undefined): boolean {
  if (!price) return false;
  const value = toCents(price);
  return value >= toCents(line.buyerPrice) && value <= toCents(line.myPrice);
}
