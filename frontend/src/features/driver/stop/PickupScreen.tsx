import { Check, Lock, PackageX, Phone, ScanBarcode } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  isDriverError,
  sealRequired,
  useFinishPickupMutation,
  type DriverStop,
  type DriverTrip,
} from '@/api/driver';
import { PhotoCapture } from '@/components/domain/driver';
import { HuScanList } from '@/components/domain/warehouse';
import { useUrlDialog } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import { formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { MobilePage } from '@/patterns/MobileShell';

import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav, usePhotoList } from '../hooks';
import { driverToast } from '../toast';

import { huItems } from './hu-items';
import { PartialPickupDrawer } from './PartialPickupDrawer';
import { SealDrawer } from './SealDrawer';
import { StopStatusAlert, type StopAlertOverride } from './StopStatusAlert';

/** SCR-502 Odbiór u sprzedawcy (Figma 42:7858). */
export function PickupScreen({ trip, stop }: { trip: DriverTrip; stop: DriverStop }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const finish = useFinishPickupMutation();
  const photos = usePhotoList();
  const sealDialog = useUrlDialog('DLG-503');
  const partialDialog = useUrlDialog('DLG-502');
  const [sealMissing, setSealMissing] = React.useState(false);
  const sealId = React.useId();

  const scanned = stop.units.filter(u => u.scanned).length;
  const total = stop.units.length;
  const done = stop.status === 'done';

  let override: StopAlertOverride | null = null;
  if (done) {
    override = {
      tone: 'success',
      title: t('driver.stop.doneTitlePickup', { time: formatTime(stop.arrivedAt) }),
      body: t('driver.stop.doneBody'),
    };
  } else if (sealMissing && !stop.seal) {
    override = {
      tone: 'danger',
      title: t('driver.stop.sealRequiredTitle'),
      body: t('driver.stop.sealRequiredBody'),
    };
  } else if (total > 0 && scanned === total) {
    override = {
      tone: 'success',
      title: t('driver.stop.allScannedTitle'),
      body: t('driver.stop.allScannedBody', { total }),
    };
  } else if (stop.partial) {
    override = {
      tone: 'info',
      title: t('driver.stop.partialTitle'),
      body: t('driver.stop.partialBody', { count: stop.partial.missing.length }),
    };
  }

  const finishPickup = () =>
    finish.mutate(
      { stopId: stop.id },
      {
        onSuccess: () => {
          driverToast.success(t('driver.stop.pickupFinished', { site: stop.site ?? stop.name }));
          nav.today();
        },
        onError: error => {
          if (isDriverError(error, 'SEAL_REQUIRED')) setSealMissing(true);
          else if (isDriverError(error, 'HU_MISSING')) partialDialog.openDialog();
          else driverToast.error(t('driver.common.loadError'));
        },
      }
    );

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
        done ? (
          <Button size='lg' className='h-12' onClick={nav.today}>
            {t('driver.common.back')}
          </Button>
        ) : (
          <Button size='lg' className='h-12' onClick={finishPickup} disabled={finish.isPending}>
            <Check aria-hidden />
            {t('driver.stop.finishPickup')}
          </Button>
        )
      }
    >
      <StopStatusAlert
        stop={stop}
        override={override}
        arrivedBody={t('driver.stop.arrivedPickupBody')}
      />
      <HuScanList
        items={huItems(stop, fmt.weight, t)}
        platform='mobile'
        expected={total}
        scanned={scanned}
      />
      <div className='flex flex-col gap-1.5'>
        <Label htmlFor={sealId} className='type-body-strong'>
          {t('driver.stop.sealLabel')}
        </Label>
        {/* 84 SCR-502.04: the seal field opens DLG-503 (number + photos). */}
        <button
          id={sealId}
          type='button'
          disabled={done}
          onClick={sealDialog.openDialog}
          aria-invalid={sealMissing && !stop.seal ? true : undefined}
          aria-haspopup='dialog'
          className={cn(
            'flex h-12 w-full cursor-pointer items-center gap-3 rounded-md border border-input bg-background px-3 text-left shadow-xs outline-none',
            'focus-visible:border-ring focus-visible:ring-[3px] focus-visible:ring-ring/50 disabled:cursor-default disabled:opacity-70 dark:bg-input/30',
            'aria-invalid:border-destructive'
          )}
        >
          <Lock aria-hidden className='size-5 shrink-0 text-muted-foreground' />
          <span
            className={cn(
              'type-body-lg truncate',
              stop.seal ? 'text-foreground' : 'text-muted-foreground'
            )}
          >
            {stop.seal?.number ?? t('driver.stop.sealPlaceholder')}
          </span>
        </button>
      </div>
      <PhotoCapture
        photos={photos.photos}
        onAdd={photos.add}
        onRemove={photos.remove}
        min={1}
        disabled={done}
      />
      {!done ? (
        <div className='flex flex-wrap gap-2'>
          <Button
            variant='outline'
            size='lg'
            className='h-12'
            onClick={partialDialog.openDialog}
            disabled={scanned === total}
          >
            <PackageX aria-hidden />
            {t('driver.stop.partial')}
          </Button>
          <Button variant='outline' size='lg' className='h-12' onClick={() => nav.scan(stop.id)}>
            <ScanBarcode aria-hidden />
            {t('driver.stop.scan')}
          </Button>
        </div>
      ) : null}
      <SealDrawer
        stop={stop}
        suggested={sealRequired(trip) ? trip.plannedSeal : ''}
        photos={photos}
        open={sealDialog.open}
        onOpenChange={sealDialog.onOpenChange}
        onSaved={() => {
          setSealMissing(false);
          sealDialog.closeDialog();
        }}
      />
      <PartialPickupDrawer
        stop={stop}
        open={partialDialog.open}
        onOpenChange={partialDialog.onOpenChange}
        onSaved={partialDialog.closeDialog}
      />
    </MobilePage>
  );
}
