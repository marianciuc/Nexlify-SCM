import { toGrosze } from '@/api/billing/invoice-money';
import { formatMoney } from '@/lib/format';

/** `+120,00 zł` in green; a zero turnover is a plain `0,00 zł` (no sign, no colour). */
export function TurnoverIn({ amount }: { amount: string }) {
  return (toGrosze(amount) ?? 0n) > 0n ? <span className='text-status-success-fg'>+{formatMoney(amount)}</span> : <span>{formatMoney(amount)}</span>;
}

export function TurnoverOut({ amount }: { amount: string }) {
  return (toGrosze(amount) ?? 0n) > 0n ? <span className='text-status-danger-fg'>−{formatMoney(amount)}</span> : <span>{formatMoney(amount)}</span>;
}
