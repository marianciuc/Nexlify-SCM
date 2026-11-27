import { useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { useDriverSync } from '@/api/driver';
import { OfflineBanner } from '@/components/domain/driver';
import type { CapturedPhoto } from '@/components/domain/driver';
import { useOnlineStatus } from '@/patterns/MobileShell';

/**
 * OfflineBanner for a driver screen (Figma OfflineBanner 19:3269): Offline while the device has no network
 * (with the number of queued actions), Syncing while the queue is sent, Synced for 3 s afterwards.
 */
export function useDriverBanner(): React.ReactNode {
  const online = useOnlineStatus();
  const sync = useDriverSync();
  if (!online) return <OfflineBanner state='offline' pendingCount={sync.pending} />;
  if (sync.phase === 'syncing')
    return <OfflineBanner state='syncing' pendingCount={sync.pending} />;
  if (sync.phase === 'synced')
    return (
      <OfflineBanner
        state='synced'
        syncedAt={sync.syncedAt ?? undefined}
        onHidden={sync.acknowledge}
      />
    );
  return null;
}

/** `true` when the browser reports location permission as denied (SCR-501 / SCR-506 X1). */
export function useGeolocationDenied(): boolean {
  const [denied, setDenied] = React.useState(false);
  React.useEffect(() => {
    if (typeof navigator === 'undefined' || !navigator.permissions?.query) return;
    let status: PermissionStatus | null = null;
    let cancelled = false;
    const update = () => setDenied(status?.state === 'denied');
    navigator.permissions
      .query({ name: 'geolocation' })
      .then(s => {
        if (cancelled) return;
        status = s;
        update();
        s.addEventListener('change', update);
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
      status?.removeEventListener('change', update);
    };
  }, []);
  return denied;
}

/** Local photo list for PhotoCapture (object URLs, revoked on removal / unmount). */
/** A captured photo with its file (uploaded to logistic's PoD store on submit). */
export type LocalPhoto = CapturedPhoto & { file?: File };

export function usePhotoList() {
  const [photos, setPhotos] = React.useState<LocalPhoto[]>([]);
  const urls = React.useRef(new Set<string>());
  React.useEffect(() => {
    const set = urls.current;
    return () => set.forEach(u => URL.revokeObjectURL(u));
  }, []);
  const add = React.useCallback((files: File[]) => {
    const next = files.map((file, i) => {
      const url = URL.createObjectURL(file);
      urls.current.add(url);
      // Kept locally until "Potwierdź doręczenie": PodScreen uploads them (POST …/stops/{id}/pod/photos).
      return { id: `${Date.now()}-${i}-${file.name}`, url, status: 'queued' as const, file };
    });
    setPhotos(prev => [...prev, ...next]);
  }, []);
  const remove = React.useCallback((id: string) => {
    setPhotos(prev => {
      const gone = prev.find(p => p.id === id);
      if (gone?.url) {
        URL.revokeObjectURL(gone.url);
        urls.current.delete(gone.url);
      }
      return prev.filter(p => p.id !== id);
    });
  }, []);
  const reset = React.useCallback(() => setPhotos([]), []);
  /** Marks photos as uploading / uploaded (thumbnail state of PhotoCapture). */
  const mark = React.useCallback((status: CapturedPhoto['status']) => {
    setPhotos(prev => prev.map(p => ({ ...p, status })));
  }, []);
  return { photos, add, remove, reset, mark };
}

/** Navigation helpers shared by the driver screens. */
export function useDriverNav() {
  const navigate = useNavigate();
  return React.useMemo(
    () => ({
      today: () => navigate({ to: '/driver/today' }),
      stop: (stopId: string, type: 'pickup' | 'delivery') =>
        navigate({ to: '/driver/stops/$stopId', params: { stopId }, search: { type } }),
      scan: (stopId: string) => navigate({ to: '/driver/stops/$stopId/scan', params: { stopId } }),
      pod: (stopId: string) => navigate({ to: '/driver/stops/$stopId/pod', params: { stopId } }),
      map: () => navigate({ to: '/driver/map' }),
      finish: () => navigate({ to: '/driver/finish' }),
      documents: () => navigate({ to: '/driver/documents' }),
    }),
    [navigate]
  );
}
