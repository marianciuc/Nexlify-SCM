import { Ellipsis, Map as MapIcon, Table2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { PlanTrip } from '@/api/logistics';
import { LoadBar, routeBgClass } from '@/components/domain/logistics';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { cn } from '@/lib/utils';

import { CrewHos } from '../shared/CrewHos';
import { useLogisticsFormat } from '../shared/format';

export interface RunTripsSectionProps {
  trips: PlanTrip[];
  /** Trip highlighted on the map (hover / focus). */
  focusedId: string | null;
  /** Trip open in the drawer. Stays marked after the pointer leaves. */
  selectedId?: string | null;
  onFocus: (id: string | null) => void;
  /** 84 SCR-403.01 → DRW-401. */
  onOpen: (id: string) => void;
  view: 'map' | 'table';
  onViewChange: (view: 'map' | 'table') => void;
}

/**
 * SCR-403 "Kursy": vehicle, stops, km, time, cost, weight/LDM load and the EU 561 crew / HOS result of every trip;
 * load bars of the focused trip.
 */
export function RunTripsSection({
  trips,
  focusedId,
  selectedId = null,
  onFocus,
  onOpen,
  view,
  onViewChange,
}: RunTripsSectionProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const focused = trips.find(trip => trip.id === focusedId) ?? trips[0];

  return (
    <Section
      title={t('logistics.run.trips.title')}
      className='h-full'
      actions={
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button variant='ghost' size='icon-sm' aria-label={t('logistics.run.trips.more')}>
              <Ellipsis aria-hidden />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align='end'>
            <DropdownMenuItem onSelect={() => onViewChange(view === 'map' ? 'table' : 'map')}>
              {view === 'map' ? <Table2 aria-hidden /> : <MapIcon aria-hidden />}
              {view === 'map' ? t('logistics.run.showTable') : t('logistics.run.showMap')}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      }
      contentClassName='flex flex-col gap-4 pt-3'
    >
      <ul aria-label={t('logistics.run.trips.label')} className='flex flex-col'>
        {trips.map(trip => {
          const active = trip.id === focusedId || trip.id === selectedId;
          return (
            <li key={trip.id} className='border-b border-border last:border-b-0'>
              <button
                type='button'
                onClick={() => onOpen(trip.id)}
                onMouseEnter={() => onFocus(trip.id)}
                onMouseLeave={() => onFocus(null)}
                onFocus={() => onFocus(trip.id)}
                onBlur={() => onFocus(null)}
                aria-label={t('logistics.run.trips.open', { id: trip.id })}
                aria-current={active ? 'true' : undefined}
                className={cn(
                  'flex w-full items-center gap-3 rounded-md px-3 py-3 text-left outline-none transition-colors hover:bg-muted/60 focus-visible:ring-2 focus-visible:ring-ring',
                  active && 'bg-accent'
                )}
              >
                <span
                  aria-hidden
                  className={cn(
                    'type-caption-strong flex size-8 shrink-0 items-center justify-center rounded-full text-primary-foreground',
                    routeBgClass(trip.route)
                  )}
                >
                  {trip.route}
                </span>
                <span className='flex min-w-0 flex-1 flex-col gap-0.5'>
                  <span className='type-body-strong truncate text-foreground'>
                    {t('logistics.run.trips.item', { id: trip.id, plate: trip.plate })}
                  </span>
                  <span className='type-caption text-muted-foreground'>
                    {t('logistics.run.trips.meta', {
                      stops: t('logistics.common.stops', { count: trip.stops.length }),
                      km: fmt.km(trip.km),
                      duration: fmt.duration(trip.durationMin),
                    })}
                  </span>
                  <CrewHos
                    variant='compact'
                    crewMode={trip.crewMode}
                    restMinutes={trip.restMinutes}
                    className='pt-0.5'
                  />
                </span>
                <span className='flex shrink-0 flex-col items-end gap-0.5'>
                  <span className='type-body-strong tabular-nums text-foreground'>
                    {fmt.money(trip.cost)}
                  </span>
                  <span className='type-caption tabular-nums text-muted-foreground'>
                    {t('logistics.run.trips.load', {
                      weight: fmt.percent(trip.weightKg / trip.weightCapacityKg),
                      ldm: fmt.percent(trip.ldm / trip.ldmCapacity),
                    })}
                  </span>
                </span>
              </button>
            </li>
          );
        })}
      </ul>
      {focused ? (
        <div className='flex flex-col gap-3'>
          <LoadBar metric='weight' value={focused.weightKg} capacity={focused.weightCapacityKg} />
          <LoadBar metric='ldm' value={focused.ldm} capacity={focused.ldmCapacity} />
        </div>
      ) : null}
    </Section>
  );
}
