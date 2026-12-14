import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from 'lucide-react';
import * as React from 'react';

import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { cn } from '@/lib/utils';

export type NoticeTone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

/** Figma Alert icons per tone. */
const NOTICE_ICON: Record<NoticeTone, LucideIcon> = {
  neutral: Info,
  info: Info,
  success: CircleCheck,
  warning: TriangleAlert,
  danger: CircleAlert,
};

export interface NoticeProps {
  tone: NoticeTone;
  title: React.ReactNode;
  /** Body text (alias of `children`). */
  description?: React.ReactNode;
  children?: React.ReactNode;
  action?: React.ReactNode;
  /** `inline` in content, `banner` = full-width strip under the page header. */
  layout?: 'inline' | 'banner';
  /** Vertically centre icon, text and action (single-line state banners). */
  align?: 'start' | 'center';
  /** Overrides the tone icon. */
  icon?: LucideIcon;
  className?: string;
}

/** Figma Alert (Inline / Banner) with the tone icon, title, text and an optional action — screen state banners. */
export function Notice({
  tone,
  title,
  description,
  children,
  action,
  layout = 'inline',
  align = 'start',
  icon,
  className,
  ...rest
}: NoticeProps & Omit<React.ComponentProps<'div'>, keyof NoticeProps>) {
  const Icon = icon ?? NOTICE_ICON[tone];
  const body = description ?? children;
  return (
    <Alert
      tone={tone}
      layout={layout}
      className={cn(
        'rounded-md',
        layout === 'banner' && 'border-x border-t',
        align === 'center' && 'items-center',
        className
      )}
      {...rest}
    >
      <Icon aria-hidden />
      <AlertTitle className='line-clamp-none'>{title}</AlertTitle>
      {body ? <AlertDescription>{body}</AlertDescription> : null}
      {action ? (
        <AlertAction className={align === 'center' ? 'self-center' : undefined}>
          {action}
        </AlertAction>
      ) : null}
    </Alert>
  );
}

/** Muted explanatory strip with an icon (Figma "note" rows under tables, cards and in dialog footers). */
export function InfoNote({
  icon: Icon = Info,
  children,
  className,
  iconClassName,
}: {
  icon?: React.ComponentType<{ className?: string; 'aria-hidden'?: boolean }>;
  children: React.ReactNode;
  className?: string;
  iconClassName?: string;
}) {
  return (
    <p
      data-slot='info-note'
      className={cn(
        'type-caption flex items-start gap-2 rounded-md border border-border bg-muted px-3 py-2.5 text-muted-foreground',
        className
      )}
    >
      <Icon aria-hidden className={cn('mt-px size-4 shrink-0', iconClassName)} />
      <span>{children}</span>
    </p>
  );
}
