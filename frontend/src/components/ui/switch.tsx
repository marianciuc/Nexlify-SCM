'use client';

import { Switch as SwitchPrimitive } from 'radix-ui';
import * as React from 'react';

import { cn } from '@/lib/utils';

/**
 * Figma `Switch` (10:509): Size sm 28×16 / default 36×20 × State Off / On / Disabled / Locked.
 * `locked` = forced by platform policy: not operable, rendered at 70 % (vs 50 % disabled). Use
 * `SwitchField` (components/forms) for the label + lock icon + tooltip reason.
 */
function Switch({
  className,
  size = 'default',
  locked = false,
  disabled,
  ...props
}: React.ComponentProps<typeof SwitchPrimitive.Root> & {
  size?: 'sm' | 'default';
  locked?: boolean;
}) {
  return (
    <SwitchPrimitive.Root
      data-slot='switch'
      data-size={size}
      data-locked={locked || undefined}
      disabled={disabled || locked}
      className={cn(
        'peer group/switch inline-flex shrink-0 items-center rounded-sm border border-transparent transition-[background-color] duration-[var(--dur-base)] ease-[var(--ease-out)] outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:cursor-not-allowed disabled:opacity-50 data-[locked]:opacity-70 data-[size=default]:h-5 data-[size=default]:w-9 data-[size=sm]:h-4 data-[size=sm]:w-7 data-[state=checked]:bg-primary data-[state=unchecked]:bg-input data-[state=unchecked]:hover:bg-foreground/50',
        className
      )}
      {...props}
    >
      <SwitchPrimitive.Thumb
        data-slot='switch-thumb'
        className={cn(
          'pointer-events-none block rounded-[1px] bg-card ring-0 transition-transform duration-[var(--dur-base)] ease-[var(--ease-out)] group-data-[size=default]/switch:size-4 group-data-[size=sm]/switch:size-3 data-[state=checked]:translate-x-full data-[state=unchecked]:translate-x-0.5 dark:data-[state=checked]:bg-primary-foreground dark:data-[state=unchecked]:bg-foreground'
        )}
      />
    </SwitchPrimitive.Root>
  );
}

export { Switch };
