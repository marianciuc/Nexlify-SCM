import {CircleDot, FileText, Gavel, type LucideIcon, Percent, Tag} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {Popover, PopoverContent, PopoverTrigger} from '@/components/ui/popover';
import {cn} from '@/lib/utils';

/** Figma `PriceSourceTag` (18:2190). Priority: umowa → przetarg → próg → cennik → bazowa. */
export type PriceSource = 'umowa' | 'cennik' | 'prog' | 'bazowa' | 'przetarg';

const SOURCE_ICON: Record<PriceSource, LucideIcon> = {
    umowa: FileText,
    cennik: Tag,
    prog: Percent,
    bazowa: CircleDot,
    przetarg: Gavel,
};

/** Negotiated sources (contract / tender) are highlighted with the accent fill. */
const NEGOTIATED: ReadonlySet<PriceSource> = new Set(['umowa', 'przetarg']);

export interface PriceSourceTagProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    source: PriceSource;
    /** Popover body: contract / tender number and validity date. Makes the tag a button. */
    detail?: React.ReactNode;
}

/** Where a line price comes from. */
export function PriceSourceTag({source, detail, className, ...props}: PriceSourceTagProps) {
    const {t} = useTranslation();
    const Icon = SOURCE_ICON[source];
    const classes = cn(
        'inline-flex w-fit items-center gap-1 whitespace-nowrap rounded-sm border border-border px-1.5 py-px type-caption-strong [&>svg]:size-3 [&>svg]:shrink-0',
        NEGOTIATED.has(source) ? 'bg-accent text-accent-foreground' : 'text-muted-foreground',
        className
    );
    const content = (
        <>
            <Icon aria-hidden="true" />
            {t(`form.priceSource.${source}`)}
        </>
    );

    if (!detail) {
        return (
            <span data-slot="price-source-tag" data-source={source} className={classes} {...props}>
                {content}
            </span>
        );
    }

    return (
        <Popover>
            <PopoverTrigger
                type="button"
                data-slot="price-source-tag"
                data-source={source}
                className={cn(classes, 'cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-ring')}
            >
                {content}
            </PopoverTrigger>
            <PopoverContent className="w-72 text-sm">{detail}</PopoverContent>
        </Popover>
    );
}

PriceSourceTag.displayName = 'PriceSourceTag';
