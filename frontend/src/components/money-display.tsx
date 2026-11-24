/**
 * Legacy money/quantity API, kept so existing routes compile. Renders through `components/money`
 * (`Money`, `QuantityDisplay`) — new code should use those directly.
 */
import {Money} from '@/components/money/Money';
import {QuantityDisplay as Quantity} from '@/components/money/QuantityDisplay';
import {formatAmount} from '@/lib/format';
import {cn} from '@/lib/utils';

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

/** @deprecated use `<Money amount format="Net" />` (always with the netto/brutto qualifier). */
export function MoneyDisplay({amount, variant = 'currency', emphasize = false, trimZeros = false, className}: MoneyDisplayProps) {
    if (variant === 'inline') {
        return (
            <span className={cn('tabular-nums whitespace-nowrap', emphasize && 'font-bold', className)}>
                {`${formatAmount(amount)} PLN`}
            </span>
        );
    }
    return (
        <Money
            amount={amount}
            format="Net"
            showBasis={false}
            layout="inline"
            size="inherit"
            trimZeros={trimZeros}
            emphasize={emphasize}
            className={className}
        />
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

/** @deprecated use `QuantityDisplay` from `components/money`. Keeps the legacy 2-decimal output. */
export function QuantityDisplay({amount, unit, emphasize = false, className}: QuantityDisplayProps) {
    return (
        <Quantity
            amount={amount}
            unit={unit}
            minimumFractionDigits={2}
            maximumFractionDigits={2}
            emphasize={emphasize}
            className={className}
        />
    );
}
