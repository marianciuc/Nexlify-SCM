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
  /** `page` (default, 64 px circle) or `inline` (inside a table/card). */
  size?: 'page' | 'inline';
  className?: string;
}

const META: Record<ErrorStateType, { icon: LucideIcon; circle: string; titleKey: string; textKey: string }> = {
  error: {
    icon: TriangleAlert,
    circle: 'bg-status-danger-bg text-status-danger-fg',
    titleKey: 'components.error.errorTitle',
    textKey: 'components.error.errorText',
  },
  noPermission: {
    icon: Lock,
    circle: 'bg-status-neutral-bg text-status-neutral-fg',
    titleKey: 'components.error.noPermissionTitle',
    textKey: 'components.error.noPermissionText',
  },
  offline: {
    icon: WifiOff,
    circle: 'bg-status-warning-bg text-status-warning-fg',
    titleKey: 'components.error.offlineTitle',
    textKey: 'components.error.offlineText',
  },
  notFound: {
    icon: Search,
    circle: 'bg-status-neutral-bg text-status-neutral-fg',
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
          'flex shrink-0 items-center justify-center rounded-full',
          isPage ? 'size-16' : 'size-10',
          meta.circle
        )}
      >
        <Icon className={isPage ? 'size-7' : 'size-5'} />
      </div>
      <p className='type-heading-3 text-foreground'>{title ?? t(meta.titleKey)}</p>
      <p className='type-body text-muted-foreground'>{text}</p>
      {type === 'error' && correlationId && (
        <div className='flex items-center gap-1.5 rounded-sm bg-muted py-1 pr-1 pl-2'>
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
