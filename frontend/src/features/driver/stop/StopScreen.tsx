import { MapPinOff } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { findStop, useDriverTripQuery } from '@/api/driver';
import { MobilePage } from '@/patterns/MobileShell';
import { StateFrame } from '@/patterns/StateFrame';

import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverNav } from '../hooks';

import { DeliveryScreen } from './DeliveryScreen';
import { PickupScreen } from './PickupScreen';

/** `/driver/stops/$stopId` — SCR-502 for a pickup stop, SCR-504 for a delivery (82: `?type=`). */
export function StopScreen({ stopId }: { stopId: string }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  if (!query.data)
    return <DriverStateScreen query={query} title={t('driver.today.title')} onBack={nav.today} />;
  const stop = findStop(query.data, stopId);
  if (!stop) {
    return (
      <MobilePage title={t('driver.stop.notFoundTitle')} onBack={nav.today}>
        <StateFrame
          type='empty'
          icon={MapPinOff}
          title={t('driver.stop.notFoundTitle')}
          description={t('driver.stop.notFoundBody')}
        />
      </MobilePage>
    );
  }
  return stop.type === 'pickup' ? (
    <PickupScreen trip={query.data} stop={stop} />
  ) : (
    <DeliveryScreen trip={query.data} stop={stop} />
  );
}
