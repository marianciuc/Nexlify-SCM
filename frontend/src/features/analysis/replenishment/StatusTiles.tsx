import { useTranslation } from 'react-i18next';

import type { ReplenishmentStatus } from '@/api/analytics/forecast-types';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { cn } from '@/lib/utils';

import { qty } from '../analysis-format';

import { STATUS_ORDER } from './replenishment-search';

export const STATUS_TONE: Record<ReplenishmentStatus, StatusTone> = {
  ORDER_NOW: 'danger',
  ORDER_SOON: 'warning',
  OVERSTOCK: 'info',
  DEAD: 'muted',
  OK: 'success',
  NO_HISTORY: 'neutral',
  EXCLUDED: 'muted',
};

/** The chip of one replenishment status ("Zamów teraz", "Wkrótce", …). */
export function ReplenishmentStatusChip({ status }: { status: ReplenishmentStatus }) {
  const { t } = useTranslation();
  return <StatusChip tone={STATUS_TONE[status]} label={t(`analysis.replenishment.status.${status}`)} />;
}

/** Counters per status; a click filters the table by that status, a second click clears it. Statuses with no product are left out. */
export function StatusTiles({ counts, value, onChange }: { counts: Record<string, number>; value?: ReplenishmentStatus; onChange: (next: ReplenishmentStatus | undefined) => void }) {
  const { t } = useTranslation();
  return (
    <div role='group' aria-label={t('analysis.replenishment.tiles.label')} className='grid grid-cols-2 gap-2 sm:grid-cols-4 xl:grid-cols-7'>
      {STATUS_ORDER.filter((s) => (counts[s] ?? 0) > 0 || s === value).map((status) => {
        const active = value === status;
        return (
          <button
            key={status}
            type='button'
            aria-pressed={active}
            data-testid={`status-tile-${status}`}
            onClick={() => onChange(active ? undefined : status)}
            className={cn(
              'flex min-w-0 flex-col items-start gap-1 rounded-md border px-3 py-2 text-left transition-colors focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none',
              active ? 'border-primary bg-accent' : 'border-border bg-card hover:bg-muted',
            )}
          >
            <span className='type-heading-3 tabular-nums text-foreground'>{qty(counts[status] ?? 0)}</span>
            <ReplenishmentStatusChip status={status} />
          </button>
        );
      })}
    </div>
  );
}
