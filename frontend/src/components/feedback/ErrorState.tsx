import { Check, Copy, Lock, RefreshCw, Search, TriangleAlert, WifiOff, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export type ErrorStateType = 'error' | 'noPermission' | 'offline' | 'notFound';

export interface ErrorStateProps {
  /** Figma ErrorState `Type`: Error (5xx/network), NoPermission (403), Offline, NotFound (404). */
  type?: ErrorStateType;
  /** Overrides the default Polish title for the type (85 §5). */
  title?: React.ReactNode;
  /** Overrides the default description. */
  description?: React.ReactNode;
  /** Error: correlation id shown in mono with a copy button (support reference). */
  correlationId?: string | null;
  /** NoPermission: name of the missing role — switches the text to "Ta funkcja wymaga roli {role}". */
  requiredRole?: string;
  /** Error / Offline: renders the primary retry button. */
  onRetry?: () => void;
  /** NoPermission / NotFound: renders "Wróć do pulpitu". */
  onBack?: () => void;
  /** Replaces the default action button(s) (e.g. a router Link styled as a button). */
  action?: React.ReactNode;
  /** `page` (default, 48 px swatch tile) or `inline` (inside a table/card). */
  size?: 'page' | 'inline';
  className?: string;
}

const META: Record<ErrorStateType, { icon: LucideIcon; circle: string; titleKey: string; textKey: string }> = {
  error: {
    icon: TriangleAlert,
    circle: 'bg-status-danger-bg text-status-danger-fg [--swatch:var(--status-danger-border)]',
    titleKey: 'components.error.errorTitle',
    textKey: 'components.error.errorText',
  },
  noPermission: {
    icon: Lock,
    circle: 'bg-card text-status-neutral-fg [--swatch:var(--status-neutral-border)]',
    titleKey: 'components.error.noPermissionTitle',
    textKey: 'components.error.noPermissionText',
  },
  offline: {
    icon: WifiOff,
    circle: 'bg-status-warning-bg text-status-warning-fg [--swatch:var(--status-warning-border)]',
    titleKey: 'components.error.offlineTitle',
    textKey: 'components.error.offlineText',
  },
  notFound: {
    icon: Search,
    circle: 'bg-card text-status-neutral-fg [--swatch:var(--status-neutral-border)]',
    titleKey: 'components.error.notFoundTitle',
    textKey: 'components.error.notFoundText',
  },
};

/** Whole-page / section error states (Figma ErrorState 11:1089). Never replaced by fixtures (spec §4.3). */
export function ErrorState({
  type = 'error',
  title,
  description,
  correlationId,
  requiredRole,
  onRetry,
  onBack,
  action,
  size = 'page',
  className,
}: ErrorStateProps) {
  const { t } = useTranslation();
  const [copied, setCopied] = React.useState(false);
  const meta = META[type];
  const Icon = meta.icon;
  const isPage = size === 'page';

  const text =
    description ??
    (type === 'noPermission' && requiredRole
      ? t('components.error.noPermissionRole', { role: requiredRole })
      : t(meta.textKey));

  const copyId = async () => {
    if (!correlationId) return;
    try {
      await navigator.clipboard.writeText(correlationId);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      // Clipboard can be unavailable (permissions/http) — the id stays selectable as text.
    }
  };

  let defaultAction: React.ReactNode = null;
  if ((type === 'error' || type === 'offline') && onRetry) {
    defaultAction = (
      <Button size={isPage ? 'default' : 'sm'} onClick={onRetry}>
        <RefreshCw aria-hidden />
        {type === 'offline' ? t('components.error.offlineRetry') : t('components.error.retry')}
      </Button>
    );
  } else if ((type === 'noPermission' || type === 'notFound') && onBack) {
    defaultAction = (
      <Button variant='outline' size={isPage ? 'default' : 'sm'} onClick={onBack}>
        {t('components.error.backToDashboard')}
      </Button>
    );
  }

  return (
    <div
      data-slot='error-state'
      data-type={type}
      role={type === 'error' ? 'alert' : 'status'}
      className={cn(
        'mx-auto flex w-full flex-col items-center text-center',
        isPage ? 'max-w-[480px] gap-3 px-6 py-12' : 'max-w-[400px] gap-2 px-4 py-6',
        className
      )}
    >
      <div
        aria-hidden
        className={cn(
          'swatch-outline flex shrink-0 items-center justify-center rounded-sm',
          isPage ? 'mb-1 size-12' : 'size-8',
          meta.circle
        )}
      >
        <Icon className={isPage ? 'size-5' : 'size-4'} />
      </div>
      <p className={cn('text-foreground', isPage ? 'type-heading-3' : 'type-body-strong')}>{title ?? t(meta.titleKey)}</p>
      <p className={cn('text-muted-foreground', isPage ? 'type-body' : 'type-caption')}>{text}</p>
      {type === 'error' && correlationId && (
        <div className='flex items-center gap-1.5 rounded-sm border border-border bg-muted py-0.5 pr-0.5 pl-2'>
          <span className='type-mono select-all text-muted-foreground'>
            {t('components.error.correlationId', { id: correlationId })}
          </span>
          <Button
            type='button'
            variant='ghost'
            size='icon-xs'
            className='size-6 text-muted-foreground'
            onClick={copyId}
            aria-label={copied ? t('components.error.copied') : t('components.error.copyId')}
            title={t('components.error.copyId')}
          >
            {copied ? <Check aria-hidden className='size-3.5' /> : <Copy aria-hidden className='size-3.5' />}
          </Button>
        </div>
      )}
      {(action ?? defaultAction) && (
        <div className='flex flex-wrap items-center justify-center gap-2'>{action ?? defaultAction}</div>
      )}
    </div>
  );
}
ErrorState.displayName = 'ErrorState';
