import { useNavigate } from '@tanstack/react-router';
import { ListOrdered, Map as MapIcon, Truck, WifiOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { LIVE_SIGNAL_LOST_MS, useLiveVehiclesQuery, type LiveVehicle } from '@/api/logistics';
import { MapPanel, type MapPanelView } from '@/components/domain/logistics';
import { EmptyState } from '@/components/feedback/EmptyState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Section } from '@/components/layout/Section';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatTime } from '@/lib/format';
import { DashboardPage, StateFrame } from '@/patterns';

import { useLogisticsPath } from '../shared/base';
import { LiveStatusChip } from '../shared/OpsStatusChip';

const signalLost = (v: LiveVehicle, now: number) => now - new Date(v.lastSignalAt).getTime() > LIVE_SIGNAL_LOST_MS;

/**
 * SCR-407 Mapa na żywo (/logistics/map): vehicle positions polled every 10 s, trip, ETA and risk, with the table
 * twin (82; 84 SCR-407.01 vehicle → trip, SCR-407.02 map ↔ table). S: vehicle without signal > 5 min.
 */
export function LiveMapScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const query = useLiveVehiclesQuery();
  const [view, setView] = React.useState<MapPanelView>('map');
  const vehicles = React.useMemo(() => query.data ?? [], [query.data]);
  const now = query.dataUpdatedAt || Date.now();
  const lost = vehicles.filter(v => signalLost(v, now));

  const openTrip = (tripId: string) => void navigate({ to: lp('/routes/$routeId'), params: { routeId: tripId } });

  const progress = (v: LiveVehicle) =>
    signalLost(v, now)
      ? t('logistics.live.noSignal', { min: Math.floor((now - new Date(v.lastSignalAt).getTime()) / 60000) })
      : t('logistics.live.progress', { stop: v.stop, stops: v.stops, eta: v.eta });

  return (
    <DashboardPage
      header={{
        title: t('logistics.live.title'),
        subtitle: t('logistics.live.subtitle', { time: query.dataUpdatedAt ? formatDateTime(query.dataUpdatedAt) : '—' }),
        actions: (
          <Button variant='outline' onClick={() => setView(view === 'map' ? 'table' : 'map')}>
            {view === 'map' ? <ListOrdered aria-hidden /> : <MapIcon aria-hidden />}
            {view === 'map' ? t('logistics.live.showTable') : t('logistics.live.showMap')}
          </Button>
        ),
      }}
      above={
        lost.length > 0 ? (
          <Alert tone='warning' layout='banner'>
            <WifiOff aria-hidden />
            <AlertTitle>{t('logistics.live.bannerTitle')}</AlertTitle>
            <AlertDescription>
              {t('logistics.live.bannerBody', {
                trips: lost.map(v => v.tripId).join(', '),
                time: formatTime(lost[0]!.lastSignalAt),
              })}
            </AlertDescription>
          </Alert>
        ) : undefined
      }
    >
      {query.isError ? (
        <StateFrame type='error' onRetry={() => void query.refetch()} />
      ) : (
        <div className='grid min-w-0 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_380px]'>
          <MapPanel
            mode={query.isLoading ? 'loading' : 'vehicles'}
            label={t('logistics.live.mapLabel')}
            view={view}
            onViewChange={setView}
            height={480}
            vehicles={vehicles.map(v => ({
              id: v.tripId,
              name: t('logistics.live.vehicleTitle', { trip: v.tripId, plate: v.plate }),
              route: v.route,
              lat: v.lat,
              lng: v.lng,
              eta: v.eta,
              detail: progress(v),
            }))}
          />
          <Section title={t('logistics.live.vehicles')} flush>
            {query.isLoading ? (
              <LoadingState preset='row' count={3} />
            ) : vehicles.length === 0 ? (
              <EmptyState size='inline' icon={Truck} title={t('logistics.live.empty')} />
            ) : (
              <ul className='divide-y divide-border'>
                {vehicles.map(v => (
                  <li key={v.tripId}>
                    <button
                      type='button'
                      onClick={() => openTrip(v.tripId)}
                      aria-label={t('logistics.live.openTrip', { trip: v.tripId })}
                      className='flex w-full items-center gap-3 px-5 py-3 text-left outline-none hover:bg-muted/50 focus-visible:ring-2 focus-visible:ring-ring'
                    >
                      <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                        <Truck className='size-4' aria-hidden />
                      </span>
                      <span className='flex min-w-0 flex-1 flex-col'>
                        <span className='type-body-strong truncate text-foreground'>
                          {t('logistics.live.vehicleTitle', { trip: v.tripId, plate: v.plate })}
                        </span>
                        <span className='type-caption truncate text-muted-foreground'>{progress(v)}</span>
                      </span>
                      <LiveStatusChip delayMin={v.delayMin} signalLost={signalLost(v, now)} />
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </Section>
        </div>
      )}
    </DashboardPage>
  );
}
