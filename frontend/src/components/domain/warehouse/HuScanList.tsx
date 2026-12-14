import { CircleCheck, CircleDashed, CircleX, Clock } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { StatusChip } from '@/components/status/StatusChip';
import { cn } from '@/lib/utils';

/** Figma HuScanList `Platform`. */
export type HuScanPlatform = 'desktop' | 'mobile';
export type HuScanStatus = 'scanned' | 'pending' | 'error';

export interface HuScanItem {
  /** SSCC / HU code (rendered in mono). */
  sscc: string;
  status: HuScanStatus;
  /** Second line, e.g. `Paleta 1 · 412 kg`. */
  detail?: string;
  /** Error rows: reason (default "Nie należy do tego zlecenia"). */
  errorMessage?: string;
}

export interface HuScanProgress {
  scanned: number;
  total: number;
  missing: number;
  /** 0–100. */
  percent: number;
}

/**
 * Expected vs scanned. Error rows are foreign units — they are not part of the expected total.
 * `expected` overrides the total when the list shows only a subset of units.
 */
export function huScanProgress(
  items: HuScanItem[],
  expected?: number,
  scannedOverride?: number
): HuScanProgress {
  const total = expected ?? items.filter(i => i.status !== 'error').length;
  const scanned = Math.min(
    total,
    scannedOverride ?? items.filter(i => i.status === 'scanned').length
  );
  const missing = Math.max(0, total - scanned);
  const percent = total > 0 ? (scanned / total) * 100 : 0;
  return { scanned, total, missing, percent };
}

export interface HuScanListProps {
  items: HuScanItem[];
  platform?: HuScanPlatform;
  /** Expected number of units when `items` is a subset (Figma: 7 of 9 with 5 rows shown). */
  expected?: number;
  /** Scanned count when `items` is a subset. */
  scanned?: number;
  className?: string;
}

const ICON = { scanned: CircleCheck, pending: CircleDashed, error: CircleX } as const;
const ICON_CLASS = {
  scanned: 'text-status-success-fg',
  pending: 'text-muted-foreground',
  error: 'text-status-danger-fg',
} as const;

/**
 * Handling units to scan (Figma HuScanList 21:2944, SCR-319 / SCR-502): "Zeskanowano N z M", missing
 * chip, progress, rows scanned / pending / error (foreign pallet). SSCC in mono; Mobile rows ≥ 48 px.
 */
export function HuScanList({
  items,
  platform = 'desktop',
  expected,
  scanned,
  className,
}: HuScanListProps) {
  const { t } = useTranslation();
  const progress = huScanProgress(items, expected, scanned);
  const mobile = platform === 'mobile';
  const label = t('ops.hu.progress', { scanned: progress.scanned, total: progress.total });

  return (
    <div
      data-slot='hu-scan-list'
      data-platform={platform}
      className={cn('flex w-full flex-col gap-2', className)}
    >
      <div className='flex items-center gap-2'>
        <h3 className='type-heading-3 min-w-0 flex-1 text-foreground'>{label}</h3>
        {progress.missing > 0 ? (
          <StatusChip
            tone='warning'
            icon={Clock}
            label={t('ops.hu.missing', { count: progress.missing })}
          />
        ) : (
          <StatusChip tone='success' label={t('ops.hu.complete')} />
        )}
      </div>
      <div
        role='progressbar'
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={progress.total}
        aria-valuenow={progress.scanned}
        className='h-1.5 w-full overflow-hidden rounded-full bg-muted'
      >
        <div
          className='h-full rounded-full bg-primary transition-[width]'
          style={{ width: `${progress.percent}%` }}
        />
      </div>
      <ul
        aria-label={t('ops.hu.listLabel')}
        className='flex flex-col overflow-hidden rounded-lg border border-border bg-card'
      >
        {items.map((item, i) => {
          const Icon = ICON[item.status];
          return (
            <li
              key={`${item.sscc}-${i}`}
              data-status={item.status}
              className={cn(
                'flex items-center border-b border-border last:border-b-0',
                mobile ? 'min-h-14 gap-3 px-3 py-2.5' : 'gap-2.5 px-3 py-2.5',
                item.status === 'error' && 'bg-status-danger-bg'
              )}
            >
              <Icon
                className={cn('shrink-0', mobile ? 'size-5' : 'size-4', ICON_CLASS[item.status])}
                aria-hidden
              />
              <span className='sr-only'>{t(`ops.hu.status.${item.status}`)}: </span>
              <div
                className={cn(
                  'flex min-w-0 flex-1 flex-col',
                  item.status === 'pending' ? 'text-muted-foreground' : 'text-foreground'
                )}
              >
                <span className='type-mono truncate'>{item.sscc}</span>
                {item.status === 'error' ? (
                  <span className='type-caption text-status-danger-fg'>
                    {item.errorMessage ?? t('ops.hu.wrong')}
                  </span>
                ) : (
                  item.detail && (
                    <span className='type-caption truncate text-muted-foreground'>
                      {item.detail}
                    </span>
                  )
                )}
              </div>
            </li>
          );
        })}
      </ul>
    </div>
  );
}
