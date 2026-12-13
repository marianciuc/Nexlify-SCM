import { ArrowLeft, CircleAlert, Navigation } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useDriverLegGeometryQuery, useDriverTripQuery, type DriverTrip } from '@/api/driver';
import { MapPanel, type MapDelivery } from '@/components/domain/logistics';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { MobilePage } from '@/patterns/MobileShell';

import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav, useGeolocationDenied } from '../hooks';

/** SCR-506 Mapa trasy (Figma 91:32444): route to the next stop, ETA, "Nawiguj" to an external app. */
export function MapScreen() {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  if (!query.data)
    return <DriverStateScreen query={query} title={t('driver.map.title')} onBack={nav.today} />;
  return <MapContent trip={query.data} />;
}

function MapContent({ trip }: { trip: DriverTrip }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const gpsDenied = useGeolocationDenied();

  const stops = [...trip.stops].sort((a, b) => a.sequence - b.sequence);
  const next = stops.find(s => s.status === 'current') ?? stops.find(s => s.status === 'upcoming');
  const previous = next ? [...stops].reverse().find(s => s.sequence < next.sequence) : undefined;
  const from = previous ?? next;
  const geometry = useDriverLegGeometryQuery(Boolean(next && from));
  const roadPoints =
    geometry.data?.road && geometry.data.points.length >= 2 ? geometry.data.points : undefined;
  const straightPoints =
    geometry.data && !geometry.data.road && geometry.data.points.length >= 2
      ? geometry.data.points
      : undefined;

  // The truck stays on the previous stop until a live position exists. The line is the road of this leg.
  const delivery: MapDelivery | undefined =
    next && from
      ? {
          road: roadPoints ? true : geometry.isError || geometry.data?.road === false ? false : undefined,
          path: roadPoints ??
            straightPoints ?? [
              { lat: from.lat, lng: from.lng },
              { lat: next.lat, lng: next.lng },
            ],
          vehicle: gpsDenied
            ? undefined
            : { lat: from.lat, lng: from.lng, name: trip.vehiclePlate },
          destination: {
            lat: next.lat,
            lng: next.lng,
            name: next.name,
            eta: next.eta,
            detail: t('driver.map.etaDetail', {
              km: next.legKm,
              window: t('driver.stop.window', { from: next.windowFrom, to: next.windowTo }),
            }),
          },
        }
      : undefined;

  const navigateExternal = () => {
    if (!next) return;
    window.open(
      `https://www.google.com/maps/dir/?api=1&destination=${next.lat},${next.lng}`,
      '_blank',
      'noopener'
    );
  };

  return (
    <MobilePage
      title={t('driver.map.title')}
      subtitle={
        next
          ? t('driver.map.subtitle', { name: next.name, eta: next.eta })
          : t('driver.map.subtitleDone')
      }
      onBack={nav.today}
      banner={banner}
      bottomSecondary={
        <Button
          variant='outline'
          size='icon-lg'
          aria-label={t('driver.common.back')}
          title={t('driver.common.back')}
          onClick={nav.today}
        >
          <ArrowLeft aria-hidden />
        </Button>
      }
      bottomAction={
        <Button size='lg' className='h-12' onClick={navigateExternal} disabled={!next}>
          <Navigation aria-hidden />
          {t('driver.map.navigate')}
        </Button>
      }
    >
      {gpsDenied ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle>{t('driver.map.gpsTitle')}</AlertTitle>
          <AlertDescription>{t('driver.map.gpsBody')}</AlertDescription>
        </Alert>
      ) : null}
      <MapPanel
        mode='single'
        delivery={delivery}
        height={420}
        label={t('driver.map.label', { number: trip.number })}
      />
      {next ? (
        <KeyValueList
          variant='card'
          items={[
            {
              key: 'next',
              label: t('driver.map.next'),
              value: t('driver.map.nextValue', { n: next.sequence, name: next.name }),
            },
            { key: 'address', label: t('driver.map.address'), value: next.address },
            {
              key: 'toGo',
              label: t('driver.map.toGo'),
              value: t('driver.map.toGoValue', {
                km: next.legKm,
                duration: fmt.duration(next.legMinutes),
              }),
            },
          ]}
        />
      ) : null}
    </MobilePage>
  );
}
