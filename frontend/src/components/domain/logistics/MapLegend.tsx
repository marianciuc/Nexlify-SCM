import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

import type { MapRoute } from './MapPanel';
import { DEPOT_LEG_DASH, STRAIGHT_LEG_DASH, routeBgClass } from './route-colors';

export interface MapLegendProps {
  routes: MapRoute[];
  highlightedId?: string | null;
  selectedId?: string | null;
  onHighlight?: (routeId: string | null) => void;
  onSelect?: (routeId: string) => void;
}

function Dash({ pattern }: { pattern?: string }) {
  return (
    <svg width='28' height='8' aria-hidden className='shrink-0 text-foreground'>
      <line
        x1='1'
        y1='4'
        x2='27'
        y2='4'
        stroke='currentColor'
        strokeWidth='2'
        strokeLinecap='round'
        strokeDasharray={pattern}
      />
    </svg>
  );
}

/**
 * Compact key under a route plan: each trip's number, colour, id, vehicle and km,
 * plus the shapes that mean pickup, delivery and the dotted depot leg.
 */
export function MapLegend({
  routes,
  highlightedId,
  selectedId,
  onHighlight,
  onSelect,
}: MapLegendProps) {
  const { t } = useTranslation();
  if (routes.length === 0) return null;
  const straight = routes.some(route => route.roads?.some(leg => !leg.road));

  return (
    <div className='absolute inset-x-3 bottom-6 z-[1000] flex flex-col gap-1 rounded-md border border-border bg-card px-2 py-1.5 text-card-foreground'>
      <ul aria-label={t('ops.map.legendLabel')} className='flex flex-wrap gap-1'>
        {routes.map(route => {
          const pressed = route.id === highlightedId || route.id === selectedId;
          const label = route.detail ? `${route.name}, ${route.detail}` : route.name;
          return (
            <li key={route.id}>
              <button
                type='button'
                aria-pressed={pressed}
                aria-label={label}
                onMouseEnter={() => onHighlight?.(route.id)}
                onMouseLeave={() => onHighlight?.(null)}
                onFocus={() => onHighlight?.(route.id)}
                onBlur={() => onHighlight?.(null)}
                onClick={() => onSelect?.(route.id)}
                className={cn(
                  'flex max-w-full cursor-pointer items-center gap-1.5 rounded-sm px-1.5 py-1 text-left outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring',
                  pressed && 'bg-accent'
                )}
              >
                <span
                  aria-hidden
                  className={cn(
                    'type-caption-strong flex size-4 shrink-0 items-center justify-center rounded-full text-primary-foreground',
                    routeBgClass(route.number)
                  )}
                >
                  {route.number}
                </span>
                <span className='type-caption truncate text-foreground'>{route.name}</span>
                {route.detail ? (
                  <span className='type-caption tabular-nums text-muted-foreground'>
                    {route.detail}
                  </span>
                ) : null}
              </button>
            </li>
          );
        })}
      </ul>
      <p className='type-caption flex flex-wrap items-center gap-x-3 gap-y-1 text-muted-foreground'>
        <span className='inline-flex items-center gap-1'>
          <span aria-hidden className='size-3 rounded-full bg-foreground' />
          {t('ops.map.pickup')}
        </span>
        <span className='inline-flex items-center gap-1'>
          <span aria-hidden className='size-3 rounded-sm bg-foreground' />
          {t('ops.map.delivery')}
        </span>
        <span className='inline-flex items-center gap-1'>
          <Dash pattern={DEPOT_LEG_DASH} />
          {t('ops.map.depotLeg')}
        </span>
        {straight ? (
          <span className='inline-flex items-center gap-1'>
            <Dash pattern={STRAIGHT_LEG_DASH} />
            {t('ops.map.straightLeg')}
          </span>
        ) : null}
      </p>
    </div>
  );
}
