import { createLink, type LinkComponent } from '@tanstack/react-router';
import { ArrowLeft } from 'lucide-react';
import * as React from 'react';

import { buttonVariants } from '@/components/ui/button-variants';
import { cn } from '@/lib/utils';

/**
 * Figma PageHeader back link ("← Zapytania dla mnie") above the page title / in the `eyebrow` slot.
 *
 * - `text` (default): primary text link with the arrow, underline on hover.
 * - `ghost`: ghost sm button pulled to the content edge (platform / finance detail screens).
 * - `link`: link-button without padding (warehouse / buyer detail screens).
 */
export type BackLinkVariant = 'text' | 'ghost' | 'link';

export const backLinkClass =
  'inline-flex w-fit items-center gap-1.5 rounded-sm type-body-strong text-primary hover:underline focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none';

export function backLinkClassName(variant: BackLinkVariant = 'text', className?: string) {
  if (variant === 'ghost')
    return cn(
      buttonVariants({ variant: 'ghost', size: 'sm' }),
      '-ml-3 w-fit text-primary hover:text-primary',
      className
    );
  if (variant === 'link')
    return cn(
      buttonVariants({ variant: 'link', size: 'sm' }),
      'h-auto self-start px-0 has-[>svg]:px-0',
      className
    );
  return cn(backLinkClass, className);
}

interface BackAnchorProps extends React.ComponentProps<'a'> {
  variant?: BackLinkVariant;
}

const BackAnchor = React.forwardRef<HTMLAnchorElement, BackAnchorProps>(function BackAnchor(
  { variant = 'text', className, children, ...props },
  ref
) {
  return (
    <a ref={ref} data-slot='back-link' className={backLinkClassName(variant, className)} {...props}>
      <ArrowLeft aria-hidden className={variant === 'text' ? 'size-4' : undefined} />
      {children}
    </a>
  );
});

/** Router-aware back link: takes every `Link` prop (`to`, `params`, `search`) plus `variant`. */
export const BackLink: LinkComponent<typeof BackAnchor> = createLink(BackAnchor);

/** Same look for a plain `href` (links built outside the router, e.g. cross-workspace URLs). */
export { BackAnchor };
