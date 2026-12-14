import * as React from 'react';

import { cn } from '@/lib/utils';

function Textarea({ className, ...props }: React.ComponentProps<'textarea'>) {
  return (
    <textarea
      data-slot='textarea'
      className={cn(
        'placeholder:text-muted-foreground selection:bg-primary selection:text-primary-foreground border-input/60 flex min-h-[80px] w-full rounded-md border bg-card px-3 py-2 text-base transition-[border-color,box-shadow,background-color] duration-[var(--dur-fast)] ease-[var(--ease-out)] outline-none hover:border-input disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-50 md:text-sm',
        'focus-visible:border-primary focus-visible:ring-1 focus-visible:ring-primary',
        'aria-invalid:border-destructive aria-invalid:bg-status-danger-bg/40 aria-invalid:focus-visible:ring-destructive',
        className
      )}
      {...props}
    />
  );
}

export { Textarea };
