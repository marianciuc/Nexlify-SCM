import * as React from 'react';

import { formatAmount, formatMoney, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

export interface MoneyDisplayProps {
    /** Amount in PLN — prefer the API decimal string (formatted exactly, no float math). */
    amount: number | string;
    /** Render as `PLN 1 234,56` if 'inline', or `1234.56 PLN` style for tables. Default: currency-styled. */
    variant?: 'currency' | 'inline';
    /** Bold weight */
    emphasize?: boolean;
    /** Truncate fractional part if 0 (useful for unit prices) */
    trimZeros?: boolean;
    className?: string;
}

/** Locale-aware PLN amount with tabular-nums so columns align. */
export function MoneyDisplay({ amount, variant = 'currency', emphasize = false, trimZeros = false, className }: MoneyDisplayProps) {
    const formatted =
        variant === 'inline' ? `${formatAmount(amount)} PLN` : formatMoney(amount, { trimZeros });

    return (
        <span
            className={cn(
                'font-mono tabular-nums whitespace-nowrap',
                emphasize && 'font-bold',
                className
            )}
        >
            {formatted}
        </span>
    );
}

export interface QuantityDisplayProps {
    /** Numeric amount (API decimal string or number) */
    amount: number | string;
    /** Optional unit, e.g. "kg", "PLN", "pal" */
    unit?: string;
    /** Show as bold (price totals) */
    emphasize?: boolean;
    className?: string;
}

export function QuantityDisplay({ amount, unit, emphasize = false, className }: QuantityDisplayProps) {
    return (
        <span
            className={cn(
                'font-mono tabular-nums whitespace-nowrap',
                emphasize && 'font-bold',
                className
            )}
        >
            {formatNumber(amount, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}
            {unit ? <span className="ml-0.5 text-xs text-muted-foreground font-sans">{unit}</span> : null}
        </span>
    );
}