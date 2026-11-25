import { type VariantProps } from 'class-variance-authority';
import { Loader } from 'lucide-react';
import { Slot as SlotPrimitive } from 'radix-ui';
import * as React from 'react';

import { buttonVariants } from '@/components/ui/button-variants';
import { cn } from '@/lib/utils';

const Slot = SlotPrimitive.Root;

function Button({
  className,
  variant,
  size,
  asChild = false,
  loading = false,
  disabled,
  children,
  ...props
}: React.ComponentProps<'button'> &
  VariantProps<typeof buttonVariants> & {
    asChild?: boolean;
    /**
     * Figma State=Loading: spinner before the label, label unchanged, button disabled and `aria-busy`.
     * Ignored with `asChild` (the child owns its content).
     */
    loading?: boolean;
  }) {
  const Comp = asChild ? Slot : 'button';
  const showSpinner = loading && !asChild;

  return (
    <Comp
      data-slot='button'
      data-loading={showSpinner || undefined}
      aria-busy={showSpinner || undefined}
      disabled={disabled || showSpinner}
      className={cn(buttonVariants({ variant, size, className }), showSpinner && 'disabled:opacity-100')}
      {...props}
    >
      {showSpinner ? (
        <>
          <Loader aria-hidden='true' className='animate-spin motion-reduce:animate-none' />
          {children}
        </>
      ) : (
        children
      )}
    </Comp>
  );
}

Button.displayName = 'Button';

export { Button };
