import { CircleAlert, CircleCheck, FileText, Flag, Map as MapIcon, Navigation } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useDriverTripQuery, type DriverStop, type DriverTrip } from '@/api/driver';
import { UserMenu } from '@/components/auth/UserMenu';
import { StopCard } from '@/components/domain/driver';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { useUrlDialog } from '@/components/overlays';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatWeekdayDate } from '@/lib/format';
import { MobilePage } from '@/patterns/MobileShell';
import { StateFrame } from '@/patterns/StateFrame';

import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav, useGeolocationDenied } from '../hooks';

import { StartTripDrawer } from './StartTripDrawer';

/** SCR-501 Mój kurs dziś (Figma 91:31691). */
export function TodayScreen() {
  const { t } = useTranslation();
  const query = useDriverTripQuery();
  if (!query.data) return <DriverStateScreen query={query} title={t('driver.today.title')} />;
  return <TodayContent trip={query.data} />;
}

function TodayContent({ trip }: { trip: DriverTrip }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const gpsDenied = useGeolocationDenied();
  const startDialog = useUrlDialog('DLG-501');

  const stops = [...trip.stops].sort((a, b) => a.sequence - b.sequence);
  const done = stops.filter(s => s.status === 'done' || s.status === 'failed').length;
  const current = stops.find(s => s.status === 'current');
  const title = t('driver.today.tripTitle', { number: trip.number });
  const subtitle = t('driver.today.subtitle', {
    date: formatWeekdayDate(trip.date),
    stops: t('driver.today.stops', { count: stops.length }),
  });

  // 84 SCR-501.04 Dokumenty → SCR-508 next to the ⋮ user menu.
  const headerActions = (
    <>
      <Button
        variant='ghost'
        size='icon-lg'
        aria-label={t('driver.today.documents')}
        title={t('driver.today.documents')}
        onClick={nav.documents}
      >
        <FileText aria-hidden />
      </Button>
      <UserMenu variant='icon' />
    </>
  );

  if (trip.status === 'FINISHED') {
    return (
      <MobilePage title={title} subtitle={subtitle} banner={banner} headerActions={headerActions}>
        <StateFrame
          type='empty'
          icon={CircleCheck}
          title={t('driver.today.finishedTitle', { number: trip.number })}
          description={t('driver.today.finishedBody')}
        />
      </MobilePage>
    );
  }

  const openStop = (stop: DriverStop) => nav.stop(stop.id, stop.type);
  // Before the run starts nothing is in progress: the first stop reads "Następny" (no stop action) and the
  // bottom bar's "Rozpocznij kurs" is the one primary. Once started, the current stop's action is the primary
  // and the bottom bar drops to the secondary "Zakończ kurs" (primary only when every stop is closed).
  const planned = trip.status === 'PLANNED';
  const allClosed = !current && done === stops.length;

  return (
    <MobilePage
      title={title}
      subtitle={subtitle}
      banner={banner}
      headerActions={headerActions}
      bottomSecondary={
        <Button
          variant='outline'
          size='icon-lg'
          aria-label={t('driver.today.map')}
          title={t('driver.today.map')}
          onClick={nav.map}
        >
          <MapIcon aria-hidden />
        </Button>
      }
      bottomAction={
        planned ? (
          <Button size='lg' className='h-12' onClick={startDialog.openDialog}>
            <Navigation aria-hidden />
            {t('driver.today.startTrip')}
          </Button>
        ) : (
          <Button
            size='lg'
            className='h-12'
            variant={allClosed ? 'default' : 'outline'}
            onClick={nav.finish}
          >
            <Flag aria-hidden />
            {t('driver.today.finishTrip')}
          </Button>
        )
      }
    >
      {gpsDenied ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle>{t('driver.today.gpsTitle')}</AlertTitle>
          <AlertDescription>{t('driver.today.gpsBody')}</AlertDescription>
        </Alert>
      ) : null}
      <KeyValueList
        variant='card'
        items={[
          {
            key: 'vehicle',
            label: t('driver.today.vehicle'),
            value: `${trip.vehiclePlate} · ${trip.vehicleType}`,
          },
          { key: 'seal', label: t('driver.today.seal'), value: trip.plannedSeal },
          {
            key: 'start',
            label: t('driver.today.start'),
            value: `${trip.depot} · ${trip.startTime}`,
          },
          {
            key: 'distance',
            label: t('driver.today.distance'),
            value: t('driver.today.distanceValue', {
              km: trip.distanceKm,
              duration: fmt.duration(trip.durationMinutes),
            }),
          },
        ]}
      />
      <section aria-labelledby='driver-stops' className='flex flex-col gap-3 pt-2'>
        <div className='flex items-center gap-3'>
          <h2 id='driver-stops' className='type-heading-3 flex-1 text-foreground'>
            {t('driver.today.stopsTitle')}
          </h2>
          <span className='type-caption text-muted-foreground'>
            {t('driver.today.progress', { done, total: stops.length })}
          </span>
        </div>
        <ol className='flex flex-col gap-3'>
          {stops.map(stop => (
            <li key={stop.id}>
              <StopCard
                type={stop.type}
                state={planned && stop.status === 'current' ? 'upcoming' : stop.status}
                sequence={stop.sequence}
                name={fmt.stopName(stop)}
                address={stop.address}
                window={t('driver.stop.window', { from: stop.windowFrom, to: stop.windowTo })}
                pallets={stop.pallets}
                failureReason={
                  stop.failure ? t(`driver.failed.reasons.${stop.failure.reason}.title`) : undefined
                }
                onOpen={() => openStop(stop)}
                onNavigate={nav.map}
                onCall={() => {
                  if (stop.contact)
                    window.location.href = `tel:${stop.contact.phone.replace(/\s/g, '')}`;
                }}
                primaryLabel={stop.type === 'pickup' ? undefined : t('ops.stop.deliver')}
                onPrimaryAction={() => (planned ? startDialog.openDialog() : openStop(stop))}
              />
            </li>
          ))}
        </ol>
      </section>
      <StartTripDrawer
        trip={trip}
        open={startDialog.open}
        onOpenChange={startDialog.onOpenChange}
        onStarted={() => (current ? openStop(current) : startDialog.closeDialog())}
      />
    </MobilePage>
  );
}
