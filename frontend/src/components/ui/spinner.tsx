import {Loader} from 'lucide-react';
import * as React from 'react';

import {cn} from '@/lib/utils';

/** Figma `Spinner` (11:943): Size 16 / 24. For actions < 1 s and inside buttons; content uses Skeleton. */
export type SpinnerSize = '16' | '24';

export interface SpinnerProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    size?: SpinnerSize;
    /** Visible text next to the icon ("Ładowanie…"). Without it the spinner is announced via `aria-label`. */
    label?: React.ReactNode;
    /** Accessible name when no visible label is given. */
    'aria-label'?: string;
}

function Spinner({size = '16', label, className, 'aria-label': ariaLabel, ...props}: SpinnerProps) {
    return (
        <span
            data-slot="spinner"
            role="status"
            aria-live="polite"
            aria-label={label ? undefined : ariaLabel}
            className={cn('inline-flex items-center gap-2 text-muted-foreground', className)}
            {...props}
        >
            <Loader
                aria-hidden="true"
                className={cn('shrink-0 animate-spin motion-reduce:animate-none', size === '24' ? 'size-6' : 'size-4')}
            />
            {label ? <span className="type-body">{label}</span> : null}
        </span>
    );
}

Spinner.displayName = 'Spinner';

export {Spinner};
