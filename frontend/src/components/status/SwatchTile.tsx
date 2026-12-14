import type {LucideIcon} from 'lucide-react';
import * as React from 'react';

import {cn} from '@/lib/utils';

import {SWATCH_FORM_CLASS, SWATCH_TILE_HATCH, type SwatchForm} from './status-meta';

export interface SwatchTileProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    form: SwatchForm;
    /** Enamel colour as a CSS value, e.g. `var(--status-success-border)`. */
    swatch: string;
    /** Optional lucide icon drawn inside the tile (solid: contrast ink; others: on a knock-out). */
    icon?: LucideIcon;
    /** Background of the knock-out behind an icon on hatched tiles (defaults to the card surface). */
    knockoutClassName?: string;
}

/**
 * The square enamel swatch tile — the signature of the RAL vocabulary. The FORM encodes state:
 * solid done/live · hatched pending · outline idle · struck cancelled.
 */
export function SwatchTile({form, swatch, icon: Icon, knockoutClassName, className, style, ...props}: SwatchTileProps) {
    return (
        <span
            data-slot="swatch-tile"
            data-form={form}
            aria-hidden="true"
            className={cn(
                'relative inline-flex size-3.5 shrink-0 items-center justify-center rounded-[1px]',
                SWATCH_FORM_CLASS[form],
                className
            )}
            style={
                {
                    '--swatch': swatch,
                    ...(form === 'hatched' ? SWATCH_TILE_HATCH : null),
                    // Idle is a short enamel strip (a fan-deck swatch edge), never a square that reads as a checkbox.
                    ...(form === 'outline'
                        ? {backgroundColor: 'color-mix(in oklch, var(--swatch) 70%, transparent)', height: '5px', border: 0}
                        : null),
                    ...style,
                } as React.CSSProperties
            }
            {...props}
        >
            {Icon && form === 'solid' ? (
                <Icon aria-hidden="true" strokeWidth={3} className="size-[78%] text-background" />
            ) : null}
            {Icon && form === 'outline' ? (
                <Icon aria-hidden="true" strokeWidth={2.75} className="size-[66%] text-[var(--swatch)]" />
            ) : null}
            {Icon && form === 'hatched' ? (
                <span className={cn('absolute inset-[2.5px] flex items-center justify-center bg-card', knockoutClassName)}>
                    <Icon aria-hidden="true" strokeWidth={3} className="size-full text-foreground" />
                </span>
            ) : null}
        </span>
    );
}

SwatchTile.displayName = 'SwatchTile';
