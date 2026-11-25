import { Lock, PackageX, PenLine, Phone, ScanBarcode } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSealCheckMutation, type DriverStop, type DriverTrip } from '@/api/driver';
import { HuScanList } from '@/components/domain/warehouse';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { useUrlDialog } from '@/components/overlays';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatTime } from '@/lib/format';
import { MobilePage } from '@/patterns/MobileShell';

import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav } from '../hooks';

import { FailedDeliveryDrawer } from './FailedDeliveryDrawer';
import { huItems } from './hu-items';
import { SealMismatchDrawer } from './SealMismatchDrawer';
import { StopStatusAlert, type StopAlertOverride } from './StopStatusAlert';

/** SCR-504 Dostawa do odbiorcy (Figma 42:8018). */
export function DeliveryScreen({ trip, stop }: { trip: DriverTrip; stop: DriverStop }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const sealCheck = useSealCheckMutation();
  const failedDialog = useUrlDialog('DLG-506');
  const mismatchDialog = useUrlDialog('DLG-505');
  const [asking, setAsking] = React.useState(false);

  const sealNumber =
    trip.stops.find(s => s.type === 'pickup' && s.seal)?.seal?.number ?? trip.plannedSeal;
  const scanned = stop.units.filter(u => u.scanned).length;
  const closed = stop.status === 'done' || stop.status === 'failed';

  const sealValue =
    stop.sealCheck === 'ok'
      ? t('driver.stop.sealOk', { number: sealNumber })
      : stop.sealCheck === 'mismatch'
        ? t('driver.stop.sealMismatch', { number: sealNumber })
        : t('driver.stop.sealUnchecked', { number: sealNumber });

  let override: StopAlertOverride | null = null;
  if (stop.status === 'done')
    override = {
      tone: 'success',
      title: t('driver.stop.doneTitleDelivery', { time: formatTime(stop.pod?.signedAt) }),
      body: t('driver.stop.doneBody'),
    };
  else if (stop.status === 'failed')
    override = {
      tone: 'danger',
      title: t('driver.stop.failedTitle'),
      body: t('ops.stop.reason', {
        reason: stop.failure ? t(`driver.failed.reasons.${stop.failure.reason}.title`) : '',
      }),
    };

  const arrivedBody =
    stop.sealCheck === 'ok'
      ? t('driver.stop.arrivedDeliverySealOk')
      : stop.sealCheck === 'mismatch'
        ? t('driver.stop.arrivedDeliverySealMismatch')
        : t('driver.stop.arrivedDeliveryBody');

  const callButton = stop.contact ? (
    <Button variant='outline' size='icon-lg' asChild>
      <a
        href={`tel:${stop.contact.phone.replace(/\s/g, '')}`}
        aria-label={t('driver.common.callTo', { name: stop.contact.name })}
      >
        <Phone aria-hidden />
      </a>
    </Button>
  ) : undefined;

  return (
    <MobilePage
      title={fmt.stopTitle(stop)}
      subtitle={t('driver.stop.subtitle', {
        n: stop.sequence,
        total: trip.stops.length,
        from: stop.windowFrom,
        to: stop.windowTo,
      })}
      onBack={nav.today}
      banner={banner}
      bottomSecondary={callButton}
      bottomAction={
        closed ? (
          <Button size='lg' className='h-12' onClick={nav.today}>
            {t('driver.common.back')}
          </Button>
        ) : (
          <Button size='lg' className='h-12' onClick={() => nav.pod(stop.id)}>
            <PenLine aria-hidden />
            {t('driver.stop.pod')}
          </Button>
        )
      }
    >
      <KeyValueList
        variant='card'
        items={[
          { key: 'address', label: t('driver.stop.address'), value: stop.address },
          ...(stop.contact
            ? [
                {
                  key: 'contact',
                  label: t('driver.stop.contact'),
                  value: t('driver.stop.contactValue', stop.contact),
                },
              ]
            : []),
          {
            key: 'units',
            label: t('driver.stop.units'),
            value: t('driver.stop.unitsValue', {
              pallets: fmt.pallets(stop.pallets),
              weight: fmt.weight(stop.weightKg),
            }),
          },
          { key: 'seal', label: t('driver.stop.seal'), value: sealValue },
          ...(stop.shipmentNumber
            ? [
                {
                  key: 'shipment',
                  label: t('driver.stop.shipment'),
                  value: stop.shipmentNumber,
                  mono: true,
                },
              ]
            : []),
        ]}
      />
      <StopStatusAlert stop={stop} override={override} arrivedBody={arrivedBody} />
      {asking && !closed ? (
        <Alert tone='info'>
          <Lock aria-hidden />
          <AlertTitle className='line-clamp-none'>
            {t('driver.stop.sealQuestion', { number: sealNumber })}
          </AlertTitle>
          <AlertDescription className='w-full grid-cols-2 gap-2 pt-2'>
            <Button
              size='lg'
              className='h-12 w-full'
              disabled={sealCheck.isPending}
              onClick={() =>
                sealCheck.mutate({ stopId: stop.id }, { onSuccess: () => setAsking(false) })
              }
            >
              {t('driver.stop.sealYes')}
            </Button>
            <Button
              size='lg'
              variant='outline'
              className='h-12 w-full'
              onClick={() => {
                setAsking(false);
                mismatchDialog.openDialog();
              }}
            >
              {t('driver.stop.sealNo')}
            </Button>
          </AlertDescription>
        </Alert>
      ) : null}
      {stop.units.length ? (
        <HuScanList
          items={huItems(stop, fmt.weight, t)}
          platform='mobile'
          expected={stop.units.length}
          scanned={scanned}
        />
      ) : null}
      {!closed ? (
        <div className='flex flex-wrap gap-2'>
          <Button variant='outline' size='lg' className='h-12' onClick={failedDialog.openDialog}>
            <PackageX aria-hidden />
            {t('driver.stop.failedDelivery')}
          </Button>
          {stop.sealCheck ? null : (
            <Button
              variant='outline'
              size='lg'
              className='h-12'
              onClick={() => setAsking(true)}
              aria-expanded={asking}
            >
              <Lock aria-hidden />
              {t('driver.stop.checkSeal')}
            </Button>
          )}
          <Button variant='outline' size='lg' className='h-12' onClick={() => nav.scan(stop.id)}>
            <ScanBarcode aria-hidden />
            {t('driver.stop.scan')}
          </Button>
        </div>
      ) : null}
      <FailedDeliveryDrawer
        stop={stop}
        depot={trip.depot}
        open={failedDialog.open}
        onOpenChange={failedDialog.onOpenChange}
        onReported={nav.today}
      />
      <SealMismatchDrawer
        stop={stop}
        expected={sealNumber}
        open={mismatchDialog.open}
        onOpenChange={mismatchDialog.onOpenChange}
        onReported={mismatchDialog.closeDialog}
      />
    </MobilePage>
  );
}
