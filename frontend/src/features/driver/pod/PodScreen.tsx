import { Camera, Check, CircleAlert, RotateCcw, TriangleAlert, WifiOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  findStop,
  useConfirmDeliveryMutation,
  useDriverTripQuery,
  type DriverStop,
} from '@/api/driver';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { isApiError } from '@/api/http';
import { uploadPodPhotos } from '@/api/logistics/pod-photos';
import { PhotoCapture, SignaturePad, type SignaturePadHandle } from '@/components/domain/driver';
import { useUrlDialog } from '@/components/overlays';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { MobilePage, useMobileShellOffline } from '@/patterns/MobileShell';

import { DriverListCard } from '../components/DriverListCard';
import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverBanner, useDriverNav, usePhotoList } from '../hooks';
import { driverToast } from '../toast';

import { DamageDrawer } from './DamageDrawer';

/** SCR-505 Potwierdzenie doręczenia (Figma 42:8156). */
export function PodScreen({ stopId }: { stopId: string }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  const stop = findStop(query.data, stopId);
  if (!query.data || !stop)
    return <DriverStateScreen query={query} title={t('driver.pod.title')} onBack={nav.today} />;
  return <PodContent stop={stop} />;
}

function PodContent({ stop }: { stop: DriverStop }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const banner = useDriverBanner();
  const offline = useMobileShellOffline();
  const confirm = useConfirmDeliveryMutation();
  const damageDialog = useUrlDialog('DLG-504');
  const photos = usePhotoList();
  const padRef = React.useRef<SignaturePadHandle>(null);
  const cameraRef = React.useRef<HTMLInputElement>(null);
  const [name, setName] = React.useState('');
  const [signed, setSigned] = React.useState(false);
  const [submitted, setSubmitted] = React.useState(false);

  const missingSignature = !signed || !name.trim();
  const showRequired = submitted && missingSignature;
  const photoError =
    submitted && photos.photos.length < 1 ? t('driver.common.photosRequired') : undefined;

  const [uploading, setUploading] = React.useState(false);

  const submit = async () => {
    setSubmitted(true);
    if (missingSignature || photos.photos.length < 1) return;
    // Live + online: the photos go to logistic's PoD store first; DELIVERED then carries the stored count.
    // Offline (or fixtures) the event is queued with the local count — the files stay on the device.
    if (!fixturesEnabled() && !offline) {
      const files = photos.photos.flatMap(p => (p.file && p.status !== 'uploaded' ? [p.file] : []));
      if (files.length) {
        setUploading(true);
        photos.mark('uploading');
        try {
          await uploadPodPhotos(stop.id, files);
          photos.mark('uploaded');
        } catch (error) {
          photos.mark('queued');
          driverToast.error(
            t('driver.pod.uploadFailed', { reason: isApiError(error) ? error.code : String(error) })
          );
          return;
        } finally {
          setUploading(false);
        }
      }
    }
    confirm.mutate(
      { stopId: stop.id, signerName: name, photos: photos.photos.length },
      {
        onSuccess: () => {
          driverToast.success(t('driver.pod.delivered', { name: stop.name }));
          nav.today();
        },
      }
    );
  };

  return (
    <MobilePage
      title={t('driver.pod.title')}
      subtitle={t('driver.pod.subtitle', { name: stop.name, shipment: stop.shipmentNumber ?? '' })}
      onBack={() => nav.stop(stop.id, stop.type)}
      banner={banner}
      bottomSecondary={
        <Button
          variant='outline'
          size='icon-lg'
          aria-label={t('driver.pod.takePhoto')}
          title={t('driver.pod.takePhoto')}
          onClick={() => cameraRef.current?.click()}
        >
          <Camera aria-hidden />
        </Button>
      }
      bottomAction={
        <Button size='lg' className='h-12' onClick={() => void submit()} disabled={confirm.isPending || uploading}>
          <Check aria-hidden />
          {t('driver.pod.submit')}
        </Button>
      }
    >
      {showRequired ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle>{t('driver.pod.requiredTitle')}</AlertTitle>
          <AlertDescription>{t('driver.pod.requiredBody')}</AlertDescription>
        </Alert>
      ) : offline ? (
        <Alert tone='warning'>
          <WifiOff aria-hidden />
          <AlertTitle>{t('driver.pod.offlineTitle')}</AlertTitle>
          <AlertDescription>{t('driver.pod.offlineBody')}</AlertDescription>
        </Alert>
      ) : null}
      <SignaturePad
        ref={padRef}
        name={name}
        onNameChange={setName}
        onChange={v => setSigned(Boolean(v.dataUrl))}
        error={showRequired ? t('driver.pod.requiredBody') : undefined}
      />
      <PhotoCapture
        photos={photos.photos}
        onAdd={photos.add}
        onRemove={photos.remove}
        min={1}
        error={photoError}
      />
      <input
        ref={cameraRef}
        type='file'
        accept='image/*'
        capture='environment'
        className='sr-only'
        tabIndex={-1}
        aria-hidden
        onChange={e => {
          if (e.target.files?.length) photos.add([...e.target.files]);
          e.target.value = '';
        }}
      />
      <div className='flex flex-wrap gap-2'>
        <Button
          variant='ghost'
          size='lg'
          className='h-12'
          onClick={() => {
            padRef.current?.clear();
            setSigned(false);
          }}
        >
          <RotateCcw aria-hidden />
          {t('ops.signature.clear')}
        </Button>
        <Button variant='outline' size='lg' className='h-12' onClick={damageDialog.openDialog}>
          <TriangleAlert aria-hidden />
          {t('driver.pod.damage')}
        </Button>
      </div>
      {stop.damages.length ? (
        <DriverListCard
          label={t('driver.pod.damagesTitle')}
          items={stop.damages.map(d => ({
            id: d.id,
            icon: TriangleAlert,
            title: t('driver.pod.damageRow', {
              label: d.label,
              kind: t(`driver.damage.kinds.${d.kind}`),
              qty: d.quantity,
            }),
            detail: d.sscc,
            detailMono: true,
          }))}
        />
      ) : null}
      <DamageDrawer
        stop={stop}
        open={damageDialog.open}
        onOpenChange={damageDialog.onOpenChange}
        onAdded={damageDialog.closeDialog}
      />
    </MobilePage>
  );
}
