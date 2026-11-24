import * as React from 'react';

import { Card } from '@/components/ui/card';
import { cn } from '@/lib/utils';

export interface SectionProps extends Omit<React.ComponentProps<'section'>, 'title'> {
  /** Section heading (heading/3). Rendered as h2 and used as the accessible name of the section. */
  title?: React.ReactNode;
  /** Caption under the title (e.g. "MAG-WAW-01 · ul. Szyszkowa 35"). */
  description?: React.ReactNode;
  /** Right side of the header (small buttons, a Tabs pill, a link). */
  actions?: React.ReactNode;
  /** Footer row separated by a border (right-aligned buttons, totals). */
  footer?: React.ReactNode;
  /** Content without inner padding — for a DataTable or list that runs edge to edge. */
  flush?: boolean;
  contentClassName?: string;
}

/**
 * Titled card section used by detail pages (Figma Card 13:759 header/content/footer; PAT-03 cards).
 */
export function Section({
  title,
  description,
  actions,
  footer,
  flush,
  className,
  contentClassName,
  children,
  ...props
}: SectionProps) {
  const headingId = React.useId();
  const hasHeader = Boolean(title ?? description ?? actions);
  return (
    <Card className={cn('overflow-hidden rounded-xl shadow-xs', className)}>
      <section aria-labelledby={title ? headingId : undefined} className='flex flex-col' {...props}>
        {hasHeader && (
          <div className='flex items-start gap-3 px-5 pt-5'>
            <div className='flex min-w-0 flex-1 flex-col gap-1'>
              {title && (
                <h2 id={headingId} className='type-heading-3 text-card-foreground'>
                  {title}
                </h2>
              )}
              {description && <p className='type-caption text-muted-foreground'>{description}</p>}
            </div>
            {actions && <div className='flex shrink-0 items-center gap-2'>{actions}</div>}
          </div>
        )}
        <div className={cn(flush ? (hasHeader ? 'pt-4' : '') : 'px-5 py-4', contentClassName)}>{children}</div>
        {footer && (
          <div className='flex flex-wrap items-center justify-end gap-2 border-t border-border px-5 py-3'>
            {footer}
          </div>
        )}
      </section>
    </Card>
  );
}
Section.displayName = 'Section';
