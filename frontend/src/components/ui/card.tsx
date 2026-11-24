import * as React from 'react';

import { cn } from '@/lib/utils';

interface CardProps extends React.ComponentProps<'div'> {
  /** Figma Card State=Hover: the whole card is clickable — shadow md on hover, focus ring. */
  interactive?: boolean;
  /** Figma Card State=Selected: 2 px primary border (1 px border + 1 px inset ring, no layout shift). */
  selected?: boolean;
}

function Card({ className, interactive, selected, ...props }: CardProps) {
  return (
    <div
      data-slot='card'
      data-interactive={interactive || undefined}
      data-selected={selected || undefined}
      className={cn(
        'bg-card text-card-foreground flex flex-col rounded-lg border border-border transition-colors',
        interactive &&
          'cursor-pointer shadow-xs transition-[box-shadow,border-color] duration-150 hover:shadow-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
        selected && 'border-primary ring-1 ring-inset ring-primary',
        className
      )}
      {...props}
    />
  );
}

function CardHeader({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='card-header'
      className={cn('flex flex-col space-y-1.5 p-4 [.border-b]:pb-4', className)}
      {...props}
    />
  );
}

function CardTitle({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='card-title'
      className={cn('leading-none font-semibold text-foreground', className)}
      {...props}
    />
  );
}

function CardDescription({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='card-description'
      className={cn('text-muted-foreground text-xs leading-relaxed', className)}
      {...props}
    />
  );
}

function CardAction({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='card-action'
      className={cn('ml-auto flex items-center gap-2', className)}
      {...props}
    />
  );
}

function CardContent({ className, ...props }: React.ComponentProps<'div'>) {
  return <div data-slot='card-content' className={cn('p-4 pt-0', className)} {...props} />;
}

function CardFooter({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot='card-footer'
      className={cn('flex items-center p-4 pt-0 [.border-t]:pt-4', className)}
      {...props}
    />
  );
}

export type { CardProps };
export { Card, CardHeader, CardFooter, CardTitle, CardAction, CardDescription, CardContent };
