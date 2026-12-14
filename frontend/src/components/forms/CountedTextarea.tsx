import * as React from 'react';

import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';

export type CountedTextareaProps = React.ComponentProps<'textarea'> & { maxLength: number };

/**
 * Textarea with the live "61 / 500" counter in the bottom-right corner (Figma Textarea counter).
 * Forwards every prop (Slot id, aria-*, ref) to the textarea itself.
 */
export const CountedTextarea = React.forwardRef<HTMLTextAreaElement, CountedTextareaProps>(
  function CountedTextarea({ className, ...props }, ref) {
    const length = String(props.value ?? '').length;
    return (
      <div className='relative'>
        <Textarea ref={ref} {...props} className={cn('min-h-[76px] pb-6', className)} />
        <span
          aria-hidden='true'
          className='pointer-events-none absolute right-3 bottom-2 type-caption text-muted-foreground tabular-nums'
        >
          {length} / {props.maxLength}
        </span>
      </div>
    );
  }
);
