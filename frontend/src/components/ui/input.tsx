import { CircleAlert } from 'lucide-react';
import * as React from 'react';

import { cn } from '@/lib/utils';

type InputProps = Omit<React.ComponentProps<'input'>, 'size' | 'prefix'> & {
  /** Figma Size: `default` 36 px, `lg` 48 px (driver app). */
  size?: 'default' | 'lg';
  /** Leading adornment: icon or text. */
  prefix?: React.ReactNode;
  /** Trailing adornment: unit text (`zł`, `szt.`, `kg`) or icon. */
  suffix?: React.ReactNode;
  /**
   * Reserve the trailing slot for the Figma error icon (shown while `aria-invalid`). Opt-in so the DOM
   * structure stays stable while typing (toggling a wrapper would remount the input and drop focus).
   */
  errorIcon?: boolean;
  /** Classes for the wrapper rendered when an adornment / error slot is used. */
  containerClassName?: string;
};

const isInvalid = (value: React.AriaAttributes['aria-invalid']) => value === true || value === 'true';

function Input({
  className,
  type,
  size = 'default',
  prefix,
  suffix,
  errorIcon = false,
  containerClassName,
  ...props
}: InputProps) {
  const invalid = isInvalid(props['aria-invalid']);
  const showErrorIcon = errorIcon && invalid && suffix === undefined;
  const wrapped = prefix !== undefined || suffix !== undefined || errorIcon;

  const input = (
    <input
      type={type}
      data-slot='input'
      data-size={size}
      className={cn(
        'file:text-foreground placeholder:text-muted-foreground selection:bg-primary selection:text-primary-foreground border-input/60 flex h-9 w-full min-w-0 rounded-md border bg-card px-3 py-1 text-base transition-[border-color,box-shadow,background-color] duration-[var(--dur-fast)] ease-[var(--ease-out)] outline-none file:inline-flex file:h-7 file:border-0 file:bg-transparent file:text-sm file:font-medium hover:border-input disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-50 md:text-sm',
        'focus-visible:border-primary focus-visible:ring-1 focus-visible:ring-primary',
        'aria-invalid:border-destructive aria-invalid:bg-status-danger-bg/40 aria-invalid:focus-visible:ring-destructive',
        'read-only:bg-muted read-only:hover:border-input/60 read-only:focus-visible:ring-0',
        size === 'lg' && 'h-12 px-4 text-base md:text-base',
        prefix !== undefined && (size === 'lg' ? 'pl-11' : 'pl-9'),
        (suffix !== undefined || showErrorIcon) && (size === 'lg' ? 'pr-12' : 'pr-10'),
        className
      )}
      {...props}
    />
  );

  if (!wrapped) return input;

  return (
    <div data-slot='input-group' className={cn('relative w-full', containerClassName)}>
      {prefix !== undefined && (
        <span
          data-slot='input-prefix'
          className={cn(
            'pointer-events-none absolute inset-y-0 left-0 flex items-center text-muted-foreground [&_svg]:size-4',
            size === 'lg' ? 'pl-4' : 'pl-3'
          )}
        >
          {prefix}
        </span>
      )}
      {input}
      {(suffix !== undefined || showErrorIcon) && (
        <span
          data-slot='input-suffix'
          className={cn(
            'pointer-events-none absolute inset-y-0 right-0 flex items-center text-sm text-muted-foreground [&_svg]:size-4',
            size === 'lg' ? 'pr-4' : 'pr-3'
          )}
        >
          {suffix ?? <CircleAlert aria-hidden='true' className='text-destructive' />}
        </span>
      )}
    </div>
  );
}

Input.displayName = 'Input';

export { Input };
export type { InputProps };
