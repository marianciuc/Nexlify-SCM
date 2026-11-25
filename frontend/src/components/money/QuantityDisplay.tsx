import * as React from 'react';

import {formatNumber} from '@/lib/format';
import {cn} from '@/lib/utils';

export interface QuantityDisplayProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    /** API decimal string or number. */
    amount: string | number | null | undefined;
    /** Unit after the number: `szt.`, `kg`, `palety`, `LDM`. Omit for a bare number. */
    unit?: string;
    maximumFractionDigits?: number;
    minimumFractionDigits?: number;
    emphasize?: boolean;
}

/** Quantity with thousands grouping and unit: `1 240 szt.`, `12,4 LDM` (vault 85 §2). */
export function QuantityDisplay({
    amount,
    unit,
    maximumFractionDigits = 2,
    minimumFractionDigits = 0,
    emphasize = false,
    className,
    ...props
}: QuantityDisplayProps) {
    return (
        <span
            data-slot="quantity"
            className={cn('font-mono whitespace-nowrap [font-variant-numeric:tabular-nums_slashed-zero]', emphasize && 'font-semibold', className)}
            {...props}
        >
            {formatNumber(amount, {maximumFractionDigits, minimumFractionDigits})}
            {unit ? <span className="ml-1 font-sans text-muted-foreground">{unit}</span> : null}
        </span>
    );
}

QuantityDisplay.displayName = 'QuantityDisplay';
