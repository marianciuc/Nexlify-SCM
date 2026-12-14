import {cva} from 'class-variance-authority';

/**
 * RAL enamel buttons: signal yellow = the primary action, white plate = secondary, gentian ring on focus.
 * Flat (no shadows), near-square (rounded-md 3px), 1px press, colour-only transitions.
 */
export const buttonVariants = cva(
    "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-md border border-transparent text-sm font-medium transition-[background-color,border-color,color] duration-[var(--dur-fast)] ease-[var(--ease-out)] active:translate-y-px disabled:pointer-events-none disabled:opacity-50 [&_svg]:pointer-events-none [&_svg:not([class*='size-'])]:size-4 shrink-0 [&_svg]:shrink-0 outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background aria-invalid:border-destructive aria-invalid:ring-destructive cursor-pointer select-none",
    {
        variants: {
            variant: {
                default: 'bg-signal text-signal-foreground font-semibold hover:bg-signal-hover',
                destructive:
                    'bg-destructive text-destructive-foreground font-semibold hover:bg-destructive/90 focus-visible:ring-destructive',
                outline:
                    'border-input/70 bg-transparent text-foreground hover:border-input hover:bg-accent hover:text-accent-foreground',
                secondary: 'border-border bg-card text-foreground hover:bg-muted',
                ghost: 'text-foreground hover:bg-accent hover:text-accent-foreground',
                link: 'border-0 text-primary underline-offset-4 hover:underline active:translate-y-0',
            },
            size: {
                default: 'h-9 px-4 py-2 text-sm has-[>svg]:px-3',
                sm: 'h-8 rounded-md gap-1.5 px-3 text-xs has-[>svg]:px-2.5',
                xs: 'h-7 rounded-md gap-1 px-2.5 text-xs has-[>svg]:px-2 [&_svg:not([class*=\'size-\'])]:size-3.5',
                lg: 'h-10 rounded-md px-5 text-sm font-semibold has-[>svg]:px-4',
                icon: 'size-9 rounded-md',
                /** Figma IconButton Size=Driver — 48 px touch target, 24 px icon. */
                'icon-lg': 'size-12 rounded-md [&_svg:not([class*=\'size-\'])]:size-6',
                'icon-sm': 'size-8 rounded-md [&_svg:not([class*=\'size-\'])]:size-3.5',
                'icon-xs': 'size-7 rounded-md [&_svg:not([class*=\'size-\'])]:size-3',
            },
        },
        defaultVariants: {
            variant: 'default',
            size: 'default',
        },
    }
);
