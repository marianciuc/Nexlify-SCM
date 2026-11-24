import { CircleCheck, RefreshCw, WifiOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { formatTime, type DateInput } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma OfflineBanner `State`. */
export type NetworkSyncState = 'offline' | 'syncing' | 'synced';

export interface OfflineBannerProps {
  state: NetworkSyncState;
  /** Events queued locally (offline) or being sent (syncing). */
  pendingCount?: number;
  /** Synced: when the last change was sent. */
  syncedAt?: DateInput;
  /** Synced banner disappears after `hideAfterMs` (Figma: 3 s). Pass `false` to keep it. */
  autoHide?: boolean;
  hideAfterMs?: number;
  /** Called when the Synced banner hides itself. */
  onHidden?: () => void;
  className?: string;
}

const STYLE: Record<NetworkSyncState, { box: string; fg: string }> = {
  offline: {
    box: 'bg-status-warning-bg border-status-warning-border',
    fg: 'text-status-warning-fg',
  },
  syncing: { box: 'bg-status-info-bg border-status-info-border', fg: 'text-status-info-fg' },
  synced: {
    box: 'bg-status-success-bg border-status-success-border',
    fg: 'text-status-success-fg',
  },
};

/**
 * Network bar of the driver app (Figma OfflineBanner 19:3269, SCR-501): Offline (events queued
 * locally), Syncing, Synced (hides after 3 s). Polite live region — announced, never steals focus.
 */
export function OfflineBanner({
  state,
  pendingCount = 0,
  syncedAt,
  autoHide = true,
  hideAfterMs = 3000,
  onHidden,
  className,
}: OfflineBannerProps) {
  const { t } = useTranslation();
  const [hidden, setHidden] = React.useState(false);
  const onHiddenRef = React.useRef(onHidden);
  onHiddenRef.current = onHidden;

  React.useEffect(() => {
    setHidden(false);
    if (state !== 'synced' || !autoHide) return;
    const id = window.setTimeout(() => {
      setHidden(true);
      onHiddenRef.current?.();
    }, hideAfterMs);
    return () => window.clearTimeout(id);
  }, [state, autoHide, hideAfterMs]);

  if (hidden) return null;

  const Icon = state === 'offline' ? WifiOff : state === 'syncing' ? RefreshCw : CircleCheck;
  const title = t(`ops.offline.${state}Title`);
  const body =
    state === 'offline'
      ? pendingCount > 0
        ? t('ops.offline.offlineBody', { count: pendingCount })
        : t('ops.offline.offlineEmpty')
      : state === 'syncing'
        ? t('ops.offline.syncingBody', { count: pendingCount })
        : t('ops.offline.syncedBody', { time: formatTime(syncedAt ?? new Date()) });

  return (
    <div
      role='status'
      aria-live='polite'
      data-slot='offline-banner'
      data-state={state}
      className={cn(
        'flex w-full items-center gap-2.5 border-b px-4 py-2.5',
        STYLE[state].box,
        className
      )}
    >
      <Icon
        aria-hidden
        className={cn(
          'size-[18px] shrink-0',
          STYLE[state].fg,
          state === 'syncing' && 'motion-safe:animate-spin'
        )}
      />
      <div className='flex min-w-0 flex-col'>
        <span className={cn('type-body-strong', STYLE[state].fg)}>{title}</span>
        <span className='type-caption text-foreground'>{body}</span>
      </div>
    </div>
  );
}
