import { Camera, Image as ImageIcon, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

/** Figma PhotoCapture `State` — derived from the photos (none / all sent / some uploading). */
export type PhotoCaptureState = 'empty' | 'captured' | 'uploading';

export interface CapturedPhoto {
  id: string;
  /** Preview URL (object URL or remote); placeholder icon when missing. */
  url?: string;
  /** `uploading` shows a progress bar on the thumbnail; `queued` = waiting offline. */
  status?: 'uploaded' | 'uploading' | 'queued';
  /** Upload progress 0–100 (uploading). */
  progress?: number;
}

export interface PhotoCaptureProps {
  photos: CapturedPhoto[];
  /** New files from the native camera / picker (compress to 1600 px before upload). */
  onAdd: (files: File[]) => void;
  onRemove?: (id: string) => void;
  /** Minimum number of photos (shown in the label). */
  min?: number;
  /** Maximum — the add tile disappears when reached. */
  max?: number;
  label?: string;
  disabled?: boolean;
  error?: string;
  className?: string;
}

export function photoCaptureState(photos: CapturedPhoto[]): PhotoCaptureState {
  if (photos.length === 0) return 'empty';
  return photos.some(p => p.status === 'uploading') ? 'uploading' : 'captured';
}

/**
 * Proof-of-delivery photos (Figma PhotoCapture 19:3367, SCR-505): 80 px thumbnails, remove, and an
 * add tile that opens the rear camera (`capture="environment"`). Uploading shows "Wysyłanie N z M…".
 */
export function PhotoCapture({
  photos,
  onAdd,
  onRemove,
  min = 1,
  max,
  label,
  disabled = false,
  error,
  className,
}: PhotoCaptureProps) {
  const { t } = useTranslation();
  const inputRef = React.useRef<HTMLInputElement>(null);
  const state = photoCaptureState(photos);
  /** Photos still to send (uploading + queued) — Figma: "Wysyłanie 1 z 2…". */
  const pending = photos.filter(p => p.status === 'uploading' || p.status === 'queued').length;
  const canAdd = !disabled && (max === undefined || photos.length < max);
  const errorId = React.useId();

  return (
    <div
      data-slot='photo-capture'
      data-state={state}
      className={cn('flex w-full flex-col gap-2', className)}
    >
      <span className='type-body-strong text-foreground'>
        {label ?? t('ops.photo.label', { min })}
      </span>
      <ul className='flex flex-wrap gap-2' aria-describedby={error ? errorId : undefined}>
        {photos.map((photo, i) => (
          <li key={photo.id} className='relative size-20 shrink-0'>
            <div className='relative size-full overflow-hidden rounded-md bg-secondary'>
              {photo.url ? (
                <img
                  src={photo.url}
                  alt={t('ops.photo.alt', { n: i + 1 })}
                  className='size-full object-cover'
                />
              ) : (
                <span
                  className='flex size-full items-center justify-center text-muted-foreground'
                  role='img'
                  aria-label={t('ops.photo.alt', { n: i + 1 })}
                >
                  <ImageIcon className='size-6' aria-hidden />
                </span>
              )}
              {photo.status === 'uploading' && (
                <span
                  role='progressbar'
                  aria-label={t('ops.photo.alt', { n: i + 1 })}
                  aria-valuemin={0}
                  aria-valuemax={100}
                  aria-valuenow={photo.progress ?? 0}
                  className='absolute inset-x-0 bottom-0 h-1 bg-primary/20'
                >
                  <span
                    className='block h-full bg-primary transition-[width]'
                    style={{ width: `${photo.progress ?? 100}%` }}
                  />
                </span>
              )}
            </div>
            {photo.status === 'queued' && <span className='sr-only'>{t('ops.photo.queued')}</span>}
            {onRemove && !disabled && (
              <button
                type='button'
                aria-label={t('ops.photo.remove', { n: i + 1 })}
                onClick={() => onRemove(photo.id)}
                // 24 px visual, 48 px hit area (D-4) via the pseudo-element.
                className='absolute top-1 right-1 flex size-6 cursor-pointer items-center justify-center rounded-full bg-background/90 text-foreground shadow-xs outline-none after:absolute after:-inset-3 focus-visible:ring-2 focus-visible:ring-ring'
              >
                <X className='size-3.5' aria-hidden />
              </button>
            )}
          </li>
        ))}
        {canAdd && (
          <li className='shrink-0'>
            <button
              type='button'
              onClick={() => inputRef.current?.click()}
              className='flex size-20 cursor-pointer flex-col items-center justify-center gap-1 rounded-md border border-dashed border-input text-foreground outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring'
            >
              <Camera className='size-6' aria-hidden />
              <span className='type-caption text-muted-foreground'>{t('ops.photo.take')}</span>
            </button>
            <input
              ref={inputRef}
              type='file'
              accept='image/*'
              capture='environment'
              multiple
              hidden
              tabIndex={-1}
              data-testid='photo-capture-input'
              onChange={e => {
                const files = Array.from(e.target.files ?? []);
                if (files.length) onAdd(files);
                e.target.value = '';
              }}
            />
          </li>
        )}
      </ul>
      {state === 'uploading' && (
        <p className='type-caption text-muted-foreground' aria-live='polite'>
          {t('ops.photo.uploading', { current: pending, total: photos.length })}
        </p>
      )}
      {error && (
        <p id={errorId} className='type-caption text-destructive'>
          {error}
        </p>
      )}
    </div>
  );
}
