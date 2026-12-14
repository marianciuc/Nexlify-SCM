import {
  CircleCheck,
  Clock,
  Loader,
  Navigation,
  Phone,
  TriangleAlert,
  type LucideIcon,
} from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { routeBgClass } from '@/components/domain/logistics/route-colors';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

/** Figma StopCard `Type`. */
export type StopType = 'pickup' | 'delivery';
/** Figma StopCard `State`. */
export type StopState = 'current' | 'upcoming' | 'done' | 'failed';

export interface StopCardProps {
  type: StopType;
  state: StopState;
  /** Stop number on the route (printed in the marker). */
  sequence: number;
  /** Route number for the marker colour (route/N). Default 1. */
  route?: number;
  /** Place name — pickup cards prefix it with "Odbiór · ". */
  name: string;
  address: string;
  /** Preformatted window, e.g. `10:00–12:00`. */
  window: string;
  pallets: number;
  /** Failed: why the stop could not be completed. */
  failureReason?: string;
  onNavigate?: () => void;
  onCall?: () => void;
  /** Current: main action ("Skanuj palety" for pickup, "Doręcz" for delivery). */
  onPrimaryAction?: () => void;
  primaryLabel?: string;
  /** Click on the whole card (open stop details) — not used for Current, which has its own actions. */
  onOpen?: () => void;
  className?: string;
}

const STATE_CHIP: Record<StopState, { tone: StatusTone; icon: LucideIcon }> = {
  current: { tone: 'progress', icon: Loader },
  upcoming: { tone: 'neutral', icon: Clock },
  done: { tone: 'success', icon: CircleCheck },
  failed: { tone: 'danger', icon: TriangleAlert },
};

/**
 * Driver stop card (Figma StopCard 19:3237, SCR-501): numbered marker in the route colour, address,
 * window and load, status. Current — primary outline and 48 px actions (navigate, call, main action).
 * Title uses body/lg for readability in the cab (D-4).
 */
export function StopCard({
  type,
  state,
  sequence,
  route = 1,
  name,
  address,
  window,
  pallets,
  failureReason,
  onNavigate,
  onCall,
  onPrimaryAction,
  primaryLabel,
  onOpen,
  className,
}: StopCardProps) {
  const { t } = useTranslation();
  const chip = STATE_CHIP[state];
  const chipLabel =
    state === 'done'
      ? t(type === 'pickup' ? 'ops.stop.state.donePickup' : 'ops.stop.state.doneDelivery')
      : t(`ops.stop.state.${state}`);
  const title = type === 'pickup' ? t('ops.stop.pickupTitle', { name }) : name;
  const muted = state === 'done';
  const interactive = !!onOpen && state !== 'current';

  const markerClass =
    state === 'done'
      ? 'bg-muted-foreground'
      : state === 'failed'
        ? 'bg-destructive'
        : routeBgClass(route);

  const content = (
    <>
      <div className='flex w-full items-center gap-2.5'>
        <span
          className={cn(
            'type-caption-strong flex size-7 shrink-0 items-center justify-center rounded-full border-2 border-background',
            state === 'done' || state === 'failed' ? 'text-background' : 'text-primary-foreground',
            markerClass
          )}
        >
          <span className='sr-only'>{t('ops.stop.number', { n: sequence })}</span>
          <span aria-hidden>{sequence}</span>
        </span>
        <div className='flex min-w-0 flex-1 flex-col'>
          <span
            className={cn(
              'type-body-lg-strong truncate',
              muted ? 'text-muted-foreground' : 'text-foreground'
            )}
          >
            {title}
          </span>
          <span className='type-body truncate text-muted-foreground'>{address}</span>
        </div>
      </div>
      <div className='flex flex-wrap items-center gap-2'>
        <StatusChip size='md' tone={chip.tone} icon={chip.icon} label={chipLabel} />
        <span className='type-body text-muted-foreground'>
          {t('ops.stop.window', { window })} · {t('ops.stop.pallets', { count: pallets })}
        </span>
      </div>
      {state === 'failed' && failureReason && (
        <p className='type-caption text-destructive'>
          {t('ops.stop.reason', { reason: failureReason })}
        </p>
      )}
    </>
  );

  return (
    <article
      data-slot='stop-card'
      data-type={type}
      data-state={state}
      aria-current={state === 'current' ? 'step' : undefined}
      className={cn(
        'relative flex w-full flex-col gap-2.5 rounded-xl bg-card p-4',
        state === 'current' ? 'border-2 border-primary' : 'border border-border',
        interactive && 'cursor-pointer hover:bg-muted/50',
        className
      )}
    >
      {interactive ? (
        <button
          type='button'
          onClick={onOpen}
          className='flex w-full cursor-pointer flex-col items-start gap-2.5 text-left outline-none after:absolute after:inset-0 after:rounded-xl focus-visible:after:ring-2 focus-visible:after:ring-ring'
        >
          {content}
        </button>
      ) : (
        content
      )}
      {state === 'current' && (
        <div className='flex w-full items-start gap-2'>
          <Button
            type='button'
            variant='outline'
            size='icon-lg'
            aria-label={t('ops.stop.navigate')}
            title={t('ops.stop.navigate')}
            onClick={onNavigate}
          >
            <Navigation aria-hidden />
          </Button>
          <Button
            type='button'
            variant='outline'
            size='icon-lg'
            aria-label={t('ops.stop.call')}
            title={t('ops.stop.call')}
            onClick={onCall}
          >
            <Phone aria-hidden />
          </Button>
          <Button
            type='button'
            size='lg'
            className='h-12 min-w-0 flex-1 text-sm font-medium'
            onClick={onPrimaryAction}
          >
            {primaryLabel ?? t(type === 'pickup' ? 'ops.stop.scanPallets' : 'ops.stop.deliver')}
          </Button>
        </div>
      )}
    </article>
  );
}
