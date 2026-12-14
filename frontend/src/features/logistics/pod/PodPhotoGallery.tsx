import { ImageIcon, ImageOff } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { usePodPhotoObjectUrl, useOrderPodPhotosQuery, type PodPhoto } from '@/api/logistics/pod-photos';
import { cn } from '@/lib/utils';

/**
 * Thumbnails of the PoD photos of an order (buyer DLG-107, seller order detail): the delivery stops of the order's
 * shipments with the photos the driver uploaded; each opens full size in a new tab (object URL).
 */
export function PodPhotoGallery({ orderId, className, hideTitle = false }: { orderId: string; className?: string; hideTitle?: boolean }) {
  const { t } = useTranslation();
  const query = useOrderPodPhotosQuery(orderId);
  const photos = (query.data ?? []).flatMap(stop => stop.photos.map(p => ({ ...p, trip: stop.tripNumber })));
  return (
    <section className={cn('flex flex-col gap-2', className)} aria-label={t('logistics.podPhotos.title')}>
      {hideTitle ? null : <p className='type-body-strong'>{t('logistics.podPhotos.title')}</p>}
      {query.isLoading ? (
        <p className='type-body text-muted-foreground'>{t('logistics.podPhotos.loading')}</p>
      ) : query.isError ? (
        <p className='type-body text-muted-foreground'>{t('logistics.podPhotos.error')}</p>
      ) : photos.length === 0 ? (
        <p className='type-body text-muted-foreground'>{t('logistics.podPhotos.empty')}</p>
      ) : (
        <ul className='flex flex-wrap gap-3' data-testid='pod-photo-gallery'>
          {photos.map((p, i) => (
            <li key={p.id}>
              <Thumbnail photo={p} n={i + 1} trip={p.trip} />
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function Thumbnail({ photo, n, trip }: { photo: PodPhoto; n: number; trip: string }) {
  const { t } = useTranslation();
  const { src, isError } = usePodPhotoObjectUrl(photo.url);
  const label = t('logistics.podPhotos.photo', { n, trip });
  if (!src) {
    return (
      <span role='img' aria-label={label} className='flex size-20 items-center justify-center rounded-md bg-muted text-muted-foreground'>
        {isError ? <ImageOff aria-hidden className='size-5' /> : <ImageIcon aria-hidden className='size-5' />}
      </span>
    );
  }
  return (
    <a
      href={src}
      target='_blank'
      rel='noreferrer'
      aria-label={t('logistics.podPhotos.open', { n })}
      className='block size-20 overflow-hidden rounded-md border border-border outline-none focus-visible:ring-2 focus-visible:ring-ring'
    >
      <img src={src} alt={label} className='size-full object-cover' data-pod-photo-id={photo.id} />
    </a>
  );
}
