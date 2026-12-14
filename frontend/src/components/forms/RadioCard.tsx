import type { LucideIcon } from 'lucide-react';
import { RadioGroup as RadioGroupPrimitive } from 'radix-ui';
import * as React from 'react';

import { RadioGroup } from '@/components/ui/radio-group';
import { cn } from '@/lib/utils';

/** Group of `RadioCard`s (Radix RadioGroup: arrow keys, one tab stop). */
export function RadioCardGroup({ className, ...props }: React.ComponentProps<typeof RadioGroup>) {
  return <RadioGroup data-slot='radio-card-group' className={cn('grid gap-3', className)} {...props} />;
}

RadioCardGroup.displayName = 'RadioCardGroup';

export interface RadioCardProps extends Omit<React.ComponentProps<typeof RadioGroupPrimitive.Item>, 'title' | 'children'> {
  title: React.ReactNode;
  description?: React.ReactNode;
  icon?: LucideIcon;
  /** Extra content on the right of the text (price, badge). */
  aside?: React.ReactNode;
}

/**
 * Figma `RadioCard` (10:467): State Off / On / Disabled. Selected = 2 px primary border + accent fill.
 * Must be rendered inside `RadioCardGroup`.
 */
export function RadioCard({ title, description, icon: Icon, aside, className, ...props }: RadioCardProps) {
  return (
    <RadioGroupPrimitive.Item
      data-slot='radio-card'
      className={cn(
        'group/radio-card flex w-full items-start gap-3 rounded-md border border-border bg-card px-4 py-3 text-left outline-none transition-colors duration-[140ms] data-[state=checked]:border-primary',
        'hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
        'data-[state=checked]:border-primary data-[state=checked]:bg-accent data-[state=checked]:ring-1 data-[state=checked]:ring-primary data-[state=checked]:ring-inset',
        'disabled:cursor-not-allowed disabled:opacity-50',
        className
      )}
      {...props}
    >
      {Icon ? <Icon aria-hidden='true' className='mt-0.5 size-5 shrink-0 text-foreground' /> : null}
      <span className='grid min-w-0 flex-1 gap-0.5'>
        <span className='type-body-strong text-foreground'>{title}</span>
        {description ? <span className='type-caption text-muted-foreground'>{description}</span> : null}
      </span>
      {aside}
      <span
        aria-hidden='true'
        className='mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full border border-input group-data-[state=checked]/radio-card:border-primary'
      >
        <RadioGroupPrimitive.Indicator className='size-2 rounded-full bg-primary' />
      </span>
    </RadioGroupPrimitive.Item>
  );
}

RadioCard.displayName = 'RadioCard';
