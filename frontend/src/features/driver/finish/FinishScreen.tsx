import { CircleAlert, CircleCheck, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  isDriverError,
  useDriverTripQuery,
  useFinishTripMutation,
  type DriverTrip,
} from '@/api/driver';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { MobilePage } from '@/patterns/MobileShell';

import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav } from '../hooks';
import { driverToast } from '../toast';

/** SCR-507 Zakończ kurs (Figma 91:32523): odometer, stop summary; X1 = stops without status. */
export function FinishScreen() {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  if (!query.data)
    return <DriverStateScreen query={query} title={t('driver.finish.title')} onBack={nav.today} />;
  return <FinishContent trip={query.data} />;
}

function FinishContent({ trip }: { trip: DriverTrip }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const finish = useFinishTripMutation();
  const startOdometer = trip.startOdometer ?? trip.odometer;
  const [odometer, setOdometer] = React.useState<number | undefined>(
    startOdometer + trip.distanceKm + 6
  );
  const [submitted, setSubmitted] = React.useState(false);

  const stops = [...trip.stops].sort((a, b) => a.sequence - b.sequence);
  const deliveries = stops.filter(s => s.type === 'delivery');
  const pickups = stops.filter(s => s.type === 'pickup');
  const delivered = deliveries.filter(s => s.status === 'done').length;
  const failed = deliveries.filter(s => s.status === 'failed').length;
  const picked = pickups.filter(s => s.status === 'done').length;
  const open = stops.filter(s => s.status === 'current' || s.status === 'upcoming');
  const closed = stops.length - open.length;
  const damages = stops.reduce((n, s) => n + s.damages.length, 0);
  const driven = odometer !== undefined ? Math.max(0, odometer - startOdometer) : 0;
  const minutes = trip.startedAt
    ? Math.max(0, Math.round((Date.now() - new Date(trip.startedAt).getTime()) / 60000))
    : 0;
  const odometerError =
    submitted && (odometer === undefined || odometer < startOdometer)
      ? t('driver.finish.odometerError', { min: startOdometer })
      : undefined;
  const finished = trip.status === 'FINISHED';

  const submit = () => {
    setSubmitted(true);
    if (odometer === undefined || odometer < startOdometer || open.length) return;
    finish.mutate(
      { odometer },
      {
        onSuccess: () => {
          driverToast.success(t('driver.finish.finished'));
          nav.today();
        },
        onError: error => {
          if (!isDriverError(error, 'STOPS_OPEN')) driverToast.error(t('driver.common.loadError'));
        },
      }
    );
  };

  return (
    <MobilePage
      title={t('driver.finish.title')}
      subtitle={t('driver.finish.subtitle', {
        number: trip.number,
        done: closed,
        total: stops.length,
      })}
      onBack={nav.today}
      banner={banner}
      bottomAction={
        <Button size='lg' className='h-12' onClick={submit} disabled={finish.isPending || finished}>
          <TriangleAlert aria-hidden />
          {t('driver.finish.submit')}
        </Button>
      }
    >
      {open.length ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle>{t('driver.finish.openTitle')}</AlertTitle>
          <AlertDescription>
            {t('driver.finish.openBody', {
              count: open.length,
              stops: open.map(s => s.sequence).join(', '),
            })}
          </AlertDescription>
        </Alert>
      ) : (
        <Alert tone='success'>
          <CircleCheck aria-hidden />
          <AlertTitle>{t('driver.finish.okTitle')}</AlertTitle>
          <AlertDescription>
            {t('driver.finish.okBody', { delivered, pickups: picked, failed })}
          </AlertDescription>
        </Alert>
      )}
      <KeyValueList
        variant='card'
        items={[
          {
            key: 'delivered',
            label: t('driver.finish.delivered'),
            value: t('driver.finish.deliveredValue', { done: delivered, total: deliveries.length }),
          },
          {
            key: 'picked',
            label: t('driver.finish.picked'),
            value: t('driver.finish.pickedValue', { done: picked, total: pickups.length }),
          },
          { key: 'damages', label: t('driver.finish.damages'), value: damages },
          { key: 'driven', label: t('driver.finish.driven'), value: fmt.km(driven) },
          { key: 'time', label: t('driver.finish.time'), value: fmt.duration(minutes) },
        ]}
      />
      <Field label={t('driver.finish.odometer')} error={odometerError} required>
        <NumberStepper
          size='driver'
          value={odometer}
          onValueChange={setOdometer}
          min={0}
          hint={null}
          className='w-[196px]'
        />
      </Field>
    </MobilePage>
  );
}
