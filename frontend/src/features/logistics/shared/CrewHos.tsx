import { BedDouble, ShieldCheck, ShieldQuestion, UserRound, UsersRound, type LucideIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { CrewMode } from '@/api/logistics';
import { StatusChip } from '@/components/status/StatusChip';
import { Badge } from '@/components/ui/badge';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import { formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { useLogisticsFormat } from './format';

const MODE_ICON: Record<CrewMode, LucideIcon> = {
  SOLO: UserRound,
  OVERNIGHT_REST: BedDouble,
  DOUBLE_CREW: UsersRound,
};

const CREW_MODES = new Set<string>(['SOLO', 'OVERNIGHT_REST', 'DOUBLE_CREW']);

/** Narrows an API value; unknown / missing values mean "not checked" (runs planned before the HOS check). */
export function toCrewMode(value: string | null | undefined): CrewMode | null {
  return value && CREW_MODES.has(value) ? (value as CrewMode) : null;
}

/** Crew mode chosen by the planner (SOLO / OVERNIGHT_REST / DOUBLE_CREW). */
export function CrewModeBadge({ mode, className }: { mode: CrewMode; className?: string }) {
  const { t } = useTranslation();
  const Icon = MODE_ICON[mode];
  return (
    <Badge variant={mode === 'SOLO' ? 'secondary' : 'outline'} className={className} data-crew-mode={mode}>
      <Icon aria-hidden />
      {t(`logistics.hos.mode.${mode}`)}
    </Badge>
  );
}

interface CrewHosProps {
  crewMode?: string | null;
  restMinutes?: number | null;
  /** Crew surcharge in PLN (overnight allowances / second driver); shown by the `full` variant when above 0. */
  crewExtraCost?: number | null;
  /**
   * `compact`: inside a clickable row (no nested interactive tooltip trigger); `full`: crew label, badge, rest time
   * and the compliance chip with the EU 561/2006 summary in a tooltip.
   */
  variant?: 'compact' | 'full';
  className?: string;
}

/**
 * Hours-of-service result of a trip (note 21 §HOS, note 22 SCR-403 / DRW-401 / SCR-406): crew mode badge, daily rest
 * on the way and a compliance indicator. A trip that reaches the plan always passed `HoursOfServiceCheck` (otherwise
 * the run fails with 422 `HOURS_OF_SERVICE_INFEASIBLE`), so a known crew mode means "compliant"; no crew mode means
 * the plan predates the check.
 */
export function CrewHos({ crewMode, restMinutes, crewExtraCost, variant = 'full', className }: CrewHosProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const mode = toCrewMode(crewMode);
  const rest = restMinutes && restMinutes > 0 ? fmt.duration(restMinutes) : null;
  const statusLabel = mode ? t('logistics.hos.compliant') : t('logistics.hos.unchecked');
  const chip = (
    <StatusChip
      tone={mode ? 'success' : 'muted'}
      icon={mode ? ShieldCheck : ShieldQuestion}
      label={statusLabel}
      data-hos={mode ? 'compliant' : 'unchecked'}
    />
  );

  if (variant === 'compact') {
    return (
      <span className={cn('flex flex-wrap items-center gap-1.5', className)}>
        {mode ? <CrewModeBadge mode={mode} /> : null}
        {rest ? <span className='type-caption text-muted-foreground'>{t('logistics.hos.rest', { duration: rest })}</span> : null}
        {chip}
      </span>
    );
  }

  return (
    <div className={cn('flex flex-wrap items-center gap-2', className)}>
      <span className='type-body text-muted-foreground'>{t('logistics.hos.crew')}:</span>
      {mode ? <CrewModeBadge mode={mode} /> : null}
      {rest ? <span className='type-body text-foreground'>{t('logistics.hos.rest', { duration: rest })}</span> : null}
      {crewExtraCost && crewExtraCost > 0 ? (
        <span className='type-body text-foreground' data-crew-extra-cost>
          {t('logistics.hos.extraCost', { amount: formatMoney(crewExtraCost) })}
        </span>
      ) : null}
      <Tooltip>
        <TooltipTrigger asChild>
          <button
            type='button'
            aria-label={t('logistics.hos.details', { status: statusLabel })}
            className='inline-flex rounded-sm outline-none focus-visible:ring-2 focus-visible:ring-ring'
          >
            {chip}
          </button>
        </TooltipTrigger>
        <TooltipContent side='bottom' className='max-w-sm text-left'>
          <span className='flex flex-col gap-1 py-0.5'>
            <span className='type-caption-strong'>{t('logistics.hos.tooltip.title')}</span>
            <span className='flex flex-col'>
              <span>• {t('logistics.hos.tooltip.break')}</span>
              <span>• {t('logistics.hos.tooltip.daily')}</span>
              <span>• {t('logistics.hos.tooltip.dailyRest')}</span>
              <span>• {t('logistics.hos.tooltip.weekly')}</span>
              <span>• {t('logistics.hos.tooltip.doubleCrew')}</span>
            </span>
            <span>
              {mode
                ? t(`logistics.hos.tooltip.modeNote.${mode}`, { duration: rest ?? fmt.duration(0) })
                : t('logistics.hos.tooltip.uncheckedNote')}
            </span>
            <span className='opacity-80'>{t('logistics.hos.tooltip.weeklyScope')}</span>
          </span>
        </TooltipContent>
      </Tooltip>
    </div>
  );
}
