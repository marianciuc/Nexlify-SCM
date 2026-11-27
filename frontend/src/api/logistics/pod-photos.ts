import { useQuery } from '@tanstack/react-query';
import * as React from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, apiBaseUrl, http, httpBlob, newIdempotencyKey } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import useAuthStore from '@/service/auth/auth-store';

/**
 * Proof-of-Delivery photos (logistic `pod` API, vault 10 §5/§8):
 *  - `POST /api/v1/logistics/driver/stops/{stopId}/pod/photos` multipart (part `file`, repeatable) — DRIVER;
 *    JPEG / PNG / WebP checked by file signature, ≤ 2 MB (413 `POD_PHOTO_TOO_LARGE`), ≤ 6 per stop;
 *  - `GET /api/v1/logistics/orders/{orderId}/pod/photos` — delivery stops of the order with their photos;
 *  - `GET /api/v1/logistics/pod/photos/{id}` — the bytes (order parties, carrier, moderator; others 403).
 */
export interface PodPhoto {
  id: string;
  stopId: string;
  seq: number;
  contentType: string;
  size: number;
  sha256: string;
  createdAt: string;
  url: string;
}

export interface PodStopPhotos {
  stopId: string;
  tripNumber: string;
  shipmentNumbers: string[];
  status: string;
  signerName: string | null;
  signedAt: string | null;
  photos: PodPhoto[];
}

async function postForm(path: string, form: FormData): Promise<Response> {
  const headers: Record<string, string> = {
    Accept: 'application/json, application/problem+json',
    'Idempotency-Key': newIdempotencyKey(),
  };
  const { accessToken } = useAuthStore.getState();
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  try {
    return await fetch(`${apiBaseUrl().replace(/\/$/, '')}${path}`, { method: 'POST', headers, body: form });
  } catch (error) {
    throw new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: error instanceof Error ? error.message : 'Network error' });
  }
}

/** Uploads the photos of a delivery stop (one request, part `file` per photo). */
export async function uploadPodPhotos(stopId: string, files: File[]): Promise<PodPhoto[]> {
  if (!files.length) return [];
  const form = () => {
    const f = new FormData();
    files.forEach(file => f.append('file', file, file.name));
    return f;
  };
  const path = `/api/v1/logistics/driver/stops/${encodeURIComponent(stopId)}/pod/photos`;
  let response = await postForm(path, form());
  if (response.status === 401 && (await useAuthStore.getState().refreshToken())) {
    response = await postForm(path, form());
  }
  const text = await response.text();
  let body: Record<string, unknown> | PodPhoto[] = {};
  try {
    body = text ? (JSON.parse(text) as Record<string, unknown> | PodPhoto[]) : {};
  } catch {
    body = {};
  }
  if (!response.ok) {
    const problem = Array.isArray(body) ? {} : body;
    throw new ApiError({
      status: response.status,
      code: String(problem.code ?? `HTTP_${response.status}`),
      detail: String(problem.detail ?? response.statusText ?? ''),
    });
  }
  return Array.isArray(body) ? body : [];
}

export const podPhotoKeys = {
  order: (tenant: string | undefined, orderId: string) => ['pod-photos', tenant, 'order', orderId] as const,
  blob: (url: string) => ['pod-photos', 'blob', url] as const,
};

/** PoD photos of an order (buyer / seller order view). Fixture mode has no photo store → empty list. */
export function useOrderPodPhotosQuery(orderId: string | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery<PodStopPhotos[]>({
    queryKey: podPhotoKeys.order(tenant, orderId ?? ''),
    enabled: Boolean(orderId) && enabled && !fixturesEnabled(),
    queryFn: () => http<PodStopPhotos[]>(`/api/v1/logistics/orders/${encodeURIComponent(orderId ?? '')}/pod/photos`),
    staleTime: 60 * 1000,
  });
}

/** Object URL of one photo (the download needs the bearer token, so `<img src>` cannot point at the API). */
export function usePodPhotoObjectUrl(url: string | undefined): { src?: string; isError: boolean } {
  const query = useQuery<Blob>({
    queryKey: podPhotoKeys.blob(url ?? ''),
    enabled: Boolean(url),
    queryFn: () => httpBlob(url ?? '', { headers: { Accept: 'image/*' } }),
    staleTime: 10 * 60 * 1000,
  });
  const [src, setSrc] = React.useState<string>();
  React.useEffect(() => {
    if (!query.data) return undefined;
    const objectUrl = URL.createObjectURL(query.data);
    setSrc(objectUrl);
    return () => URL.revokeObjectURL(objectUrl);
  }, [query.data]);
  return { src, isError: query.isError };
}
