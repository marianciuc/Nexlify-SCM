import { CircleAlert, CircleCheck, Info, MapPin } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useArriveMutation, type DriverStop } from '@/api/driver';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatTime } from '@/lib/format';

export interface StopAlertOverride {
  tone: 'success' | 'danger' | 'info' | 'warning';
  title: React.ReactNode;
  body: React.ReactNode;
}

/**
 * Top alert of SCR-502 / SCR-504: a specific message (X/S states) when given, otherwise the arrival
 * state — "Jesteś na miejscu (07:04)" or the "Jestem na miejscu" action (84 SCR-502.01 / SCR-504.01 ⇄ ARRIVED).
 */
export function StopStatusAlert({
  stop,
  override,
  arrivedBody,
}: {
  stop: DriverStop;
  override?: StopAlertOverride | null;
  arrivedBody: React.ReactNode;
}) {
  const { t } = useTranslation();
  const arrive = useArriveMutation();

  if (override) {
    const Icon =
      override.tone === 'danger' ? CircleAlert : override.tone === 'success' ? CircleCheck : Info;
    return (
      <Alert tone={override.tone}>
        <Icon aria-hidden />
        <AlertTitle>{override.title}</AlertTitle>
        <AlertDescription>{override.body}</AlertDescription>
      </Alert>
    );
  }

  if (stop.arrivedAt) {
    return (
      <Alert tone='success'>
        <CircleCheck aria-hidden />
        <AlertTitle>
          {t('driver.stop.arrivedTitle', { time: formatTime(stop.arrivedAt) })}
        </AlertTitle>
        <AlertDescription>{arrivedBody}</AlertDescription>
      </Alert>
    );
  }

  return (
    <Alert tone='info'>
      <MapPin aria-hidden />
      <AlertTitle>{t('driver.stop.notArrivedTitle')}</AlertTitle>
      <AlertDescription className='gap-3'>
        <p>{t('driver.stop.notArrivedBody')}</p>
        <Button
          size='lg'
          className='h-12 w-full'
          disabled={arrive.isPending}
          onClick={() => arrive.mutate({ stopId: stop.id })}
        >
          <MapPin aria-hidden />
          {t('driver.stop.arrive')}
        </Button>
      </AlertDescription>
    </Alert>
  );
}
