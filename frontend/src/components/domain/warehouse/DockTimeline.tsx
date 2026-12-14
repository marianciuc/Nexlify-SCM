import { useTranslation } from 'react-i18next';

import type { StatusTone } from '@/components/status/status-meta';
import { TIME_ZONE, formatTime, type DateInput } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma DockTimeline `View` (only Day exists). */
export type DockTimelineView = 'day';

export interface Dock {
  id: string;
  /** e.g. `Rampa 1`. */
  label: string;
}

export interface DockSlot {
  id: string;
  dockId: string;
  start: DateInput;
  end: DateInput;
  /** Short label, e.g. `DST/0087 · Załadunek` (document number + dock-slot status, 81 §3). */
  label: string;
  /** Dock-slot status tone. */
  tone: StatusTone;
}

export interface DockTimelineProps {
  docks: Dock[];
  slots: DockSlot[];
  view?: DockTimelineView;
  /** First and last (exclusive) hour of the grid, Europe/Warsaw. Default 6–18. */
  startHour?: number;
  endHour?: number;
  /** Position of the "now" line; omit to hide it. */
  now?: DateInput;
  /** Minimum width of one hour column in px (Figma 72); columns stretch to fill the card. */
  hourWidth?: number;
  onSlotClick?: (slot: DockSlot) => void;
  className?: string;
}

const TONE_CLASS: Record<StatusTone, string> = {
  neutral: 'bg-status-neutral-bg border-status-neutral-border text-status-neutral-fg',
  info: 'bg-status-info-bg border-status-info-border text-status-info-fg',
  progress: 'bg-status-progress-bg border-status-progress-border text-status-progress-fg',
  warning: 'bg-status-warning-bg border-status-warning-border text-status-warning-fg',
  success: 'bg-status-success-bg border-status-success-border text-status-success-fg',
  danger: 'bg-status-danger-bg border-status-danger-border text-status-danger-fg',
  muted: 'bg-status-muted-bg border-status-muted-border text-status-muted-fg',
};

const LABEL_W = 120;
const ROW_H = 48;

const warsawClock = new Intl.DateTimeFormat('en-GB', {
  timeZone: TIME_ZONE,
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
});

/** Minutes since midnight in Europe/Warsaw. */
export function warsawMinutes(value: DateInput): number | null {
  if (value === null || value === undefined) return null;
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) return null;
  const parts = warsawClock.formatToParts(date);
  const h = Number(parts.find(p => p.type === 'hour')?.value ?? 0);
  const m = Number(parts.find(p => p.type === 'minute')?.value ?? 0);
  return h * 60 + m;
}

/**
 * Dock schedule (Figma DockTimeline 21:2822, SCR-318 / SCR-413): docks × hours, slots in dock-slot
 * status tones with the document number, red "now" line. Scrolls horizontally on narrow screens.
 */
export function DockTimeline({
  docks,
  slots,
  view = 'day',
  startHour = 6,
  endHour = 18,
  now,
  hourWidth = 72,
  onSlotClick,
  className,
}: DockTimelineProps) {
  const { t } = useTranslation();
  const hours = Array.from({ length: Math.max(1, endHour - startHour) }, (_, i) => startHour + i);
  const gridMin = startHour * 60;
  const span = hours.length * 60;
  const trackW = hours.length * hourWidth;
  /** Fraction (0–1) of the track for a minute of the day, clamped to the grid. */
  const frac = (minutes: number) => Math.min(1, Math.max(0, (minutes - gridMin) / span));

  const nowMin = warsawMinutes(now);
  const showNow = nowMin !== null && nowMin >= gridMin && nowMin <= gridMin + span;

  return (
    <div
      data-slot='dock-timeline'
      data-view={view}
      role='region'
      aria-label={t('ops.dock.label')}
      tabIndex={0}
      className={cn(
        'max-w-full overflow-x-auto rounded-lg border border-border bg-card outline-none focus-visible:ring-2 focus-visible:ring-ring',
        className
      )}
    >
      <div className='relative w-full' style={{ minWidth: LABEL_W + trackW }}>
        <div className='flex h-8 bg-muted' aria-hidden>
          <div
            className='type-caption-strong sticky left-0 z-10 flex shrink-0 items-center bg-muted px-3 text-muted-foreground'
            style={{ width: LABEL_W }}
          >
            {t('ops.dock.dock')}
          </div>
          {hours.map(h => (
            <div
              key={h}
              className='type-caption flex min-w-0 flex-1 items-center px-1.5 text-muted-foreground tabular-nums'
            >
              {String(h).padStart(2, '0')}:00
            </div>
          ))}
        </div>

        <ul>
          {docks.map(dock => {
            const dockSlots = slots.filter(s => s.dockId === dock.id);
            return (
              <li
                key={dock.id}
                className='relative flex border-b border-border last:border-b-0'
                style={{ height: ROW_H }}
              >
                <div
                  className='type-body-strong sticky left-0 z-10 flex shrink-0 items-center border-r border-border bg-card px-3 text-foreground'
                  style={{ width: LABEL_W }}
                >
                  {dock.label}
                </div>
                <div className='relative min-w-0 flex-1'>
                  {hours.slice(1).map((h, i) => (
                    <span
                      key={h}
                      aria-hidden
                      className='absolute inset-y-0 w-px bg-border'
                      style={{ left: `${((i + 1) / hours.length) * 100}%` }}
                    />
                  ))}
                  <ul aria-label={dock.label}>
                    {dockSlots.map(slot => {
                      const s = warsawMinutes(slot.start);
                      const e = warsawMinutes(slot.end);
                      if (s === null || e === null) return null;
                      const from = frac(s);
                      const to = frac(e);
                      if (to <= from) return null;
                      const left = `calc(${from * 100}% + 2px)`;
                      const width = `max(24px, calc(${(to - from) * 100}% - 4px))`;
                      const a11y = t('ops.dock.slot', {
                        dock: dock.label,
                        from: formatTime(slot.start),
                        to: formatTime(slot.end),
                        label: slot.label,
                      });
                      const Comp = onSlotClick ? 'button' : 'div';
                      return (
                        <li key={slot.id}>
                          <Comp
                            {...(onSlotClick
                              ? { type: 'button' as const, onClick: () => onSlotClick(slot) }
                              : {})}
                            title={a11y}
                            aria-label={a11y}
                            className={cn(
                              'type-caption-strong absolute top-1.5 flex h-9 items-center overflow-hidden rounded-sm border px-2 text-left outline-none',
                              TONE_CLASS[slot.tone],
                              onSlotClick &&
                                'cursor-pointer hover:brightness-95 focus-visible:ring-2 focus-visible:ring-ring'
                            )}
                            style={{ left, width }}
                          >
                            <span className='truncate'>{slot.label}</span>
                          </Comp>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              </li>
            );
          })}
        </ul>

        {showNow && (
          <span
            role='img'
            aria-label={t('ops.dock.now', { time: formatTime(now) })}
            className='pointer-events-none absolute top-0 bottom-0 z-20 w-0.5 bg-destructive'
            style={{ left: `calc(${LABEL_W}px + (100% - ${LABEL_W}px) * ${frac(nowMin)} - 1px)` }}
          />
        )}
      </div>
    </div>
  );
}
