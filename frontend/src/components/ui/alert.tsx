import { cva, type VariantProps } from 'class-variance-authority';
import * as React from 'react';

import { cn } from '@/lib/utils';

/**
 * `variant` = original shadcn look (default / destructive) — kept for backward compatibility.
 * `tone` × `layout` = Figma Alert (11:743): status palette, Inline (in content) or Banner (full-width strip
 * under the topbar). Put the icon as the first child, then AlertTitle, AlertDescription, optional AlertAction.
 */
const alertVariants = cva(
  'relative w-full rounded-lg border border-border px-4 py-3 text-sm grid has-[>svg]:grid-cols-[calc(var(--spacing)*4)_1fr] grid-cols-[0_1fr] has-[>svg]:gap-x-3 gap-y-0.5 items-start [&>svg]:size-4 [&>svg]:translate-y-0.5 [&>svg]:text-current',
  {
    variants: {
      variant: {
        default: 'bg-card text-card-foreground',
        destructive:
          'border-status-danger-border bg-status-danger-bg text-status-danger-fg [&>svg]:text-current *:data-[slot=alert-description]:text-foreground',
      },
      tone: {
        neutral: 'bg-status-neutral-bg border-status-neutral-border text-status-neutral-fg',
        info: 'bg-status-info-bg border-status-info-border text-status-info-fg',
        success: 'bg-status-success-bg border-status-success-border text-status-success-fg',
        warning: 'bg-status-warning-bg border-status-warning-border text-status-warning-fg',
        danger: 'bg-status-danger-bg border-status-danger-border text-status-danger-fg',
      },
      layout: {
        inline:
          'has-[>svg]:grid-cols-[calc(var(--spacing)*4.5)_1fr_auto] grid-cols-[0_1fr_auto] [&>svg]:size-[18px] [&>svg]:translate-y-px',
        banner:
          'items-center rounded-none border-x-0 border-t-0 px-4 py-2.5 sm:px-6 has-[>svg]:grid-cols-[calc(var(--spacing)*4)_1fr_auto] sm:has-[>svg]:grid-cols-[calc(var(--spacing)*4)_auto_1fr_auto] gap-x-2 [&>svg]:translate-y-0 sm:*:data-[slot=alert-description]:col-start-3 sm:*:data-[slot=alert-description]:row-start-1 sm:*:data-[slot=alert-action]:col-start-4 sm:*:data-[slot=alert-action]:row-span-1 sm:*:data-[slot=alert-action]:self-center',
      },
    },
    compoundVariants: [
      {
        tone: ['neutral', 'info', 'success', 'warning', 'danger'],
        className: '*:data-[slot=alert-description]:text-foreground',
      },
    ],
    defaultVariants: {
      variant: 'default',
    },
  }
);

type AlertProps = React.ComponentProps<'div'> & VariantProps<typeof alertVariants>;

function Alert({ className, variant, tone, layout, role, ...props }: AlertProps) {
  const hasTone = tone !== undefined && tone !== null;
  return (
    <div
      data-slot='alert'
      data-tone={tone ?? undefined}
      data-layout={layout ?? undefined}
      // Figma: role="alert" only for danger; other tones are polite status messages.
      role={role ?? (hasTone && tone !== 'danger' ? 'status' : 'alert')}
      className={cn(
        alertVariants({ variant: hasTone ? null : variant, tone, layout: layout ?? (hasTone ? 'inline' : null) }),
        className
      )}
      {...props}
    />
  );
}

function AlertTitle({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='alert-title'
      className={cn('col-start-2 line-clamp-1 min-h-4 font-semibold', className)}
      {...props}
    />
  );
}

function AlertDescription({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='alert-description'
      className={cn(
        'text-muted-foreground col-start-2 grid justify-items-start gap-1 text-sm [&_p]:leading-relaxed',
        className
      )}
      {...props}
    />
  );
}

/** Trailing action area (button and/or dismiss) — Figma Alert `action` + `dismiss`. */
function AlertAction({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='alert-action'
      className={cn(
        'col-start-3 row-span-2 row-start-1 flex items-center gap-2 self-start text-foreground',
        className
      )}
      {...props}
    />
  );
}

export { Alert, AlertTitle, AlertDescription, AlertAction };
