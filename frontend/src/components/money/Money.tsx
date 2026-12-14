import {ArrowDown, ArrowUp, Lock} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {formatDelta, formatMoney, formatVat, taxBasisLabel} from '@/lib/format';
import {cn} from '@/lib/utils';

import {addDecimal, vatOf} from './decimal';

/** Figma `Money` (18:2154) `Format` property. */
export type MoneyFormat = 'Net' | 'Gross' | 'Breakdown' | 'DeltaUp' | 'DeltaDown' | 'Hidden';

export interface MoneyProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    /** API decimal string (`"12480.00"`). Never converted to a float. */
    amount: string | number | null | undefined;
    format?: MoneyFormat;
    currency?: string;
    /** Breakdown: VAT rate in percent points (default 23). */
    vatRate?: number;
    /** Breakdown: VAT amount from the API; computed exactly from `amount × vatRate` when omitted. */
    vatAmount?: string;
    /** Breakdown: gross amount from the API; computed as net + VAT when omitted. */
    grossAmount?: string;
    /** DeltaUp/DeltaDown: deviation in percent points, e.g. `"4.5"` or `"-2.2"`. */
    delta?: string | number;
    /** DeltaUp/DeltaDown: what the delta compares against, e.g. `"umowa"` → `+4,5 % vs umowa`. */
    deltaReference?: string;
    /**
     * Who loses when the amount goes up. `'buyer'` (default): up = danger, down = success (Figma);
     * `'seller'`: up = success, down = danger.
     */
    deltaPerspective?: 'buyer' | 'seller';
    /** Show the `netto`/`brutto` qualifier (Net/Gross). Default true — only dense legacy cells hide it. */
    showBasis?: boolean;
    /** `stack` (Figma: qualifier under the amount) or `inline` (`12 480,00 zł netto` on one line). */
    layout?: 'stack' | 'inline';
    align?: 'start' | 'end';
    /** Drop `,00` (unit prices in dense tables). */
    trimZeros?: boolean;
    emphasize?: boolean;
    /** `default` = Figma body/strong 14 px; `inherit` takes font size/weight from the parent (KPI, totals). */
    size?: 'default' | 'inherit';
    /**
     * `format="Hidden"` (Cost=Hidden, role without the cost permission) renders nothing by default.
     * Set to render the Figma placeholder (lock + `••••• zł` + "brak uprawnienia") where an empty cell would
     * be confusing.
     */
    showHiddenPlaceholder?: boolean;
}

/** PLN amount with net/gross qualifier, breakdown and deltas (vault 85 §2). Tabular figures, right-aligned. */
export function Money({
    amount,
    format = 'Net',
    currency = 'PLN',
    vatRate = 23,
    vatAmount,
    grossAmount,
    delta,
    deltaReference,
    deltaPerspective = 'buyer',
    showBasis = true,
    layout = 'stack',
    align = 'end',
    trimZeros = false,
    emphasize = false,
    size = 'default',
    showHiddenPlaceholder = false,
    className,
    ...props
}: MoneyProps) {
    const {t} = useTranslation();
    const money = (value: string | number | null | undefined) => formatMoney(value, {currency, trimZeros});

    const rootClass = cn(
        'inline-flex tabular-nums whitespace-nowrap',
        layout === 'stack' ? 'flex-col gap-0.5' : 'flex-row items-baseline gap-1',
        layout === 'stack' && (align === 'end' ? 'items-end text-right' : 'items-start text-left'),
        className
    );
    // Amounts are JetBrains Mono, tabular, slashed zero (type-mono); `inherit` keeps the caller's size.
    const amountClass = cn(
        size === 'default' ? 'type-mono-strong text-foreground' : 'font-mono [font-variant-numeric:tabular-nums_slashed-zero]',
        emphasize && 'font-semibold'
    );
    const captionClass = 'type-caption text-muted-foreground';

    if (format === 'Hidden') {
        if (!showHiddenPlaceholder) return null;
        return (
            <span data-slot="money" data-format={format} className={rootClass} {...props}>
                <span className="inline-flex items-center gap-1 type-body-strong text-muted-foreground" aria-label={t('form.money.hiddenLabel')}>
                    <Lock aria-hidden="true" className="size-3" />
                    <span aria-hidden="true">••••• zł</span>
                </span>
                <span className={captionClass} aria-hidden="true">
                    {t('form.money.hidden')}
                </span>
            </span>
        );
    }

    if (format === 'Breakdown') {
        const vat = vatAmount ?? (amount === null || amount === undefined ? null : vatOf(amount, vatRate));
        const gross = grossAmount ?? (vat === null || amount === null || amount === undefined ? null : addDecimal(amount, vat));
        return (
            <span data-slot="money" data-format={format} className={cn(rootClass, 'flex-col gap-0.5')} {...props}>
                <span className={amountClass}>
                    {money(amount)} {taxBasisLabel('net')}
                </span>
                <span className={captionClass}>+ {formatVat(vatRate, vat, {currency})}</span>
                <span className="font-mono text-xs font-medium text-foreground [font-variant-numeric:tabular-nums_slashed-zero]">
                    {money(gross)} {taxBasisLabel('gross')}
                </span>
            </span>
        );
    }

    if (format === 'DeltaUp' || format === 'DeltaDown') {
        const up = format === 'DeltaUp';
        const bad = deltaPerspective === 'buyer' ? up : !up;
        const Arrow = up ? ArrowUp : ArrowDown;
        return (
            <span data-slot="money" data-format={format} className={rootClass} {...props}>
                <span className={amountClass}>{money(amount)}</span>
                {delta !== undefined ? (
                    <span
                        className={cn(
                            'inline-flex items-center gap-0.5 font-mono text-xs font-medium [font-variant-numeric:tabular-nums_slashed-zero]',
                            bad ? 'text-status-danger-fg' : 'text-status-success-fg'
                        )}
                    >
                        <Arrow aria-hidden="true" className="size-3" />
                        {formatDelta(delta)}
                        {deltaReference ? ` ${t('form.money.vsReference', {reference: deltaReference})}` : null}
                    </span>
                ) : null}
            </span>
        );
    }

    const basis: 'net' | 'gross' = format === 'Gross' ? 'gross' : 'net';
    return (
        <span data-slot="money" data-format={format} className={rootClass} {...props}>
            <span className={amountClass}>{money(amount)}</span>
            {showBasis ? <span className={captionClass}>{taxBasisLabel(basis)}</span> : null}
        </span>
    );
}

Money.displayName = 'Money';
