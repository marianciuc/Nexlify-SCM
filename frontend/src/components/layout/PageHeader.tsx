import { ArrowLeft } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export type PageHeaderType = 'list' | 'detail';

export interface PageHeaderProps {
  /** Already-translated title (H1, one per page) or any inline element. */
  title: React.ReactNode;
  /** Item count shown beside the title in muted mono (e.g. `148`). Format it with `lib/format`. */
  count?: React.ReactNode;
  /** List: one-line description under the title. */
  subtitle?: React.ReactNode;
  /** Right-aligned actions: max one primary (default) + secondary (outline) + ⋯ menu (Figma PageHeader). */
  actions?: React.ReactNode;
  /** Breadcrumb / eyebrow slot rendered above the title. */
  eyebrow?: React.ReactNode;
  /**
   * Figma PageHeader `Type`. Defaults to `detail` when `onBack`/`backButton`/`status`/`meta` is given,
   * otherwise `list`.
   */
  type?: PageHeaderType;
  /** Detail: status chip (StatusChip md) next to the title. */
  status?: React.ReactNode;
  /** Detail: metadata row (company · date · totals). Pass an array to get the 16 px gaps. */
  meta?: React.ReactNode | React.ReactNode[];
  /** Detail: renders the ghost ← button (aria-label "Wróć"). */
  onBack?: () => void;
  /** Detail: custom back control (e.g. a router Link with `buttonVariants`) — replaces `onBack`. */
  backButton?: React.ReactNode;
  /** Detail: document numbers are shown in JetBrains Mono. */
  monoTitle?: boolean;
  className?: string;
}

/**
 * Page header (Figma PageHeader 17:2677). List = title + description + actions; Detail = back, document
 * number, status chip, metadata row, actions. Backward compatible with the original
 * `components/page-header.tsx` API ({title, subtitle, actions, eyebrow, className}).
 */
export function PageHeader({
  title,
  count,
  subtitle,
  actions,
  eyebrow,
  type,
  status,
  meta,
  onBack,
  backButton,
  monoTitle,
  className,
}: PageHeaderProps) {
  const { t } = useTranslation();
  const hasBack = Boolean(backButton ?? onBack);
  const resolvedType: PageHeaderType = type ?? (hasBack || status || meta ? 'detail' : 'list');
  const metaItems = Array.isArray(meta) ? meta.filter(Boolean) : meta ? [meta] : [];

  return (
    <header
      data-slot='page-header'
      data-type={resolvedType}
      className={cn('flex flex-col gap-3 md:flex-row md:items-end md:justify-between', className)}
    >
      <div className='flex min-w-0 flex-1 flex-col gap-1'>
        {eyebrow}
        <div className='flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-2'>
          {hasBack &&
            (backButton ?? (
              <Button
                type='button'
                variant='ghost'
                size='icon-sm'
                onClick={onBack}
                aria-label={t('components.pageHeader.back')}
                className='-my-1 shrink-0 self-center [&_svg]:size-4'
              >
                <ArrowLeft aria-hidden />
              </Button>
            ))}
          <h1
            className={cn(
              'type-heading-1 min-w-0 break-words text-foreground',
              monoTitle && 'font-mono font-medium tracking-tight [font-variant-numeric:tabular-nums_slashed-zero]'
            )}
          >
            {title}
          </h1>
          {count !== undefined && count !== null && count !== '' ? (
            <span data-slot='page-header-count' className='type-mono text-muted-foreground'>
              {count}
            </span>
          ) : null}
          {status ? <span className='inline-flex self-center'>{status}</span> : null}
        </div>
        {subtitle && <p className='type-body text-muted-foreground'>{subtitle}</p>}
        {metaItems.length > 0 && (
          <div
            className={cn(
              'type-caption flex flex-wrap gap-x-4 gap-y-1 text-muted-foreground',
              hasBack && 'md:pl-11'
            )}
          >
            {metaItems.map((item, i) => (
              <span key={i}>{item}</span>
            ))}
          </div>
        )}
      </div>
      {actions && <div className='flex shrink-0 flex-wrap items-center gap-2'>{actions}</div>}
    </header>
  );
}
PageHeader.displayName = 'PageHeader';
