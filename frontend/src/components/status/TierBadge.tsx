import {BadgeCheck, Clock, Info, type LucideIcon, Percent, ShieldCheck, Star} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {Popover, PopoverContent, PopoverTrigger} from '@/components/ui/popover';
import {cn} from '@/lib/utils';

import {type StatusTone, swatchForm, TONE_SWATCH} from './status-meta';
import {SwatchTile} from './SwatchTile';

/** Figma `TierBadge` (18:2329): Scale × Level. Square corners distinguish a tier from a status chip. */
export type TierScale = 'buyer' | 'kyb' | 'delivery' | 'seller' | 'margin';
export type TierLevel = 'Good' | 'Mid' | 'Bad';

const SCALE_ICON: Record<TierScale, LucideIcon> = {
    buyer: ShieldCheck,
    kyb: BadgeCheck,
    delivery: Clock,
    seller: Star,
    margin: Percent,
};

const LEVEL_CLASS: Record<TierLevel, string> = {
    Good: 'bg-status-success-bg text-status-success-fg border-status-success-border/45',
    Mid: 'bg-status-warning-bg text-status-warning-fg border-status-warning-border/45',
    Bad: 'bg-status-danger-bg text-status-danger-fg border-status-danger-border/45',
};

const LEVEL_TONE: Record<TierLevel, StatusTone> = {Good: 'success', Mid: 'warning', Bad: 'danger'};

const LEVEL_KNOCKOUT: Record<TierLevel, string> = {
    Good: 'bg-status-success-bg',
    Mid: 'bg-status-warning-bg',
    Bad: 'bg-status-danger-bg',
};

export interface TierBadgeProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    scale: TierScale;
    level: TierLevel;
    /** Interpolated into the label: seller score (`92`), margin (`14,2 %`). Format it with `lib/format`. */
    value?: string;
    /** Overrides the i18n label entirely (e.g. buyer tier B: `t('tier.buyer.B')`). */
    label?: React.ReactNode;
    /** Content of the ⓘ popover (e.g. RiskFactorList). Without it the ⓘ trigger is not rendered. */
    explanation?: React.ReactNode;
}

/** Risk / reliability tier badge (vault 81 §3.1). */
export function TierBadge({scale, level, value, label, explanation, className, ...props}: TierBadgeProps) {
    const {t} = useTranslation();
    const Icon = SCALE_ICON[scale];
    const tone = LEVEL_TONE[level];
    const form = swatchForm(tone);
    const text = label ?? t(`tier.${scale}.${level}`, {value: value ?? ''});

    return (
        <span
            data-slot="tier-badge"
            data-scale={scale}
            data-level={level}
            data-form={form}
            className={cn(
                'inline-flex h-5.5 w-fit shrink-0 items-center gap-1.5 whitespace-nowrap rounded-sm border pl-1 pr-1.5 type-caption-strong [&_svg]:shrink-0',
                LEVEL_CLASS[level],
                className
            )}
            {...props}
        >
            <SwatchTile
                form={form}
                swatch={TONE_SWATCH[tone]}
                icon={Icon}
                knockoutClassName={LEVEL_KNOCKOUT[level]}
                className="size-3.5"
            />
            <span>{text}</span>
            {explanation ? (
                <Popover>
                    <PopoverTrigger
                        type="button"
                        aria-label={t('tier.explain')}
                        className="-mr-0.5 inline-flex rounded-sm p-0.5 outline-none transition-colors duration-[140ms] hover:bg-foreground/10 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                    >
                        <Info aria-hidden="true" className="size-3" />
                    </PopoverTrigger>
                    <PopoverContent className="w-80 text-sm">{explanation}</PopoverContent>
                </Popover>
            ) : null}
        </span>
    );
}

TierBadge.displayName = 'TierBadge';
