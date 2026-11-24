import { Eye, EyeOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

import { routeBgClass } from './route-colors';

/** Figma RouteLegendItem `State`. */
export type RouteLegendState = 'default' | 'highlighted' | 'hidden';

export interface RouteLegendItemProps {
  /** Figma `Route` 1–8 (higher numbers wrap the colour, the number stays). */
  route: number;
  state?: RouteLegendState;
  /** e.g. `TR-0411 · WX 12341`. */
  title: React.ReactNode;
  /** e.g. `5 przystanków · 93 km`. */
  subtitle?: React.ReactNode;
  /** Plain-text route name for the eye button label (defaults to `title` when it is a string). */
  name?: string;
  /** Eye button: show / hide the route on the map. */
  onVisibilityChange?: (visible: boolean) => void;
  /** Hover / focus of the row → highlight the route on the map. */
  onHighlightChange?: (highlighted: boolean) => void;
  className?: string;
}

/**
 * Legend row of a route plan (Figma RouteLegendItem 19:2799, SCR-403): numbered route marker,
 * vehicle + stats, eye toggle. Highlighted on hover/focus, Hidden dims the row.
 */
export function RouteLegendItem({
  route,
  state = 'default',
  title,
  subtitle,
  name,
  onVisibilityChange,
  onHighlightChange,
  className,
}: RouteLegendItemProps) {
  const { t } = useTranslation();
  const hidden = state === 'hidden';
  const label = name ?? (typeof title === 'string' ? title : String(route));
  const Icon = hidden ? EyeOff : Eye;

  return (
    <div
      data-slot='route-legend-item'
      data-state={state}
      onPointerEnter={() => !hidden && onHighlightChange?.(true)}
      onPointerLeave={() => onHighlightChange?.(false)}
      onFocus={() => !hidden && onHighlightChange?.(true)}
      onBlur={() => onHighlightChange?.(false)}
      className={cn(
        'flex items-center gap-2 rounded-md px-2 py-1.5 transition-colors',
        state === 'highlighted' && 'bg-accent',
        className
      )}
    >
      <span
        aria-hidden
        className={cn(
          'type-caption-strong flex size-5 shrink-0 items-center justify-center rounded-full border-2 border-background text-primary-foreground',
          routeBgClass(route),
          hidden && 'opacity-50'
        )}
      >
        {route}
      </span>
      <div className={cn('flex min-w-0 flex-1 flex-col', hidden && 'opacity-50')}>
        <span className='type-body-strong truncate text-foreground'>{title}</span>
        {subtitle && (
          <span className='type-caption truncate text-muted-foreground'>{subtitle}</span>
        )}
      </div>
      <button
        type='button'
        aria-pressed={!hidden}
        aria-label={
          hidden ? t('ops.legend.show', { name: label }) : t('ops.legend.hide', { name: label })
        }
        onClick={() => onVisibilityChange?.(hidden)}
        className='-m-1 flex size-8 shrink-0 cursor-pointer items-center justify-center rounded-md text-muted-foreground outline-none hover:bg-muted hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring'
      >
        <Icon className='size-4' aria-hidden />
      </button>
    </div>
  );
}
