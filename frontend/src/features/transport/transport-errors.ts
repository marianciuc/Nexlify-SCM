import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorCopy, type ApiErrorCopy } from '@/lib/api-error-copy';
import { formatTime } from '@/lib/format';

/** Codes of the partner fleet that have Polish copy under `transport.errors.{CODE}` (WS-6 §7.4). */
export const TRANSPORT_ERROR_CODES = [
  'FLEET_ACCESS_DENIED',
  'PLANNING_RUN_TOO_SOON',
  'PLANNING_POOL_TOO_LARGE',
  'SELF_DELIVERY_NOT_READY',
  'MODULE_NOT_ENABLED',
  'PLAN_DOWNGRADE_BLOCKED',
  'DELIVERY_ADDRESS_REQUIRED',
  'SALES_ORDER_DELIVERY_LOCKED',
] as const;
const KNOWN = new Set<string>(TRANSPORT_ERROR_CODES);

/** The moment a partner may start the next planning run (`nextAllowedAt` of 409 PLANNING_RUN_TOO_SOON), or null. */
export function nextAllowedAt(error: unknown): string | null {
  if (!isApiError(error) || error.code !== 'PLANNING_RUN_TOO_SOON') return null;
  const value = error.extra.nextAllowedAt;
  return typeof value === 'string' && !Number.isNaN(new Date(value).getTime()) ? value : null;
}

function params(error: unknown): Record<string, unknown> {
  if (!isApiError(error)) return {};
  const at = nextAllowedAt(error);
  const number = (key: string) => (typeof error.extra[key] === 'number' ? error.extra[key] : 0);
  return {
    time: at ? formatTime(at) : '',
    openTrips: number('openTrips'),
    openShipments: number('openShipments'),
    openSellerOrders: number('openSellerOrders'),
  };
}

/**
 * API error -> Polish copy of the partner fleet. A code without copy gets the generic text (with the correlation id),
 * never the raw code or the server's message.
 */
export function transportErrorCopy(t: TFunction, error: unknown): ApiErrorCopy {
  return apiErrorCopy(t, error, {
    scope: 'transport.errors',
    known: KNOWN,
    params: params(error),
    generic: {
      title: 'transport.errors.generic.title',
      description: 'transport.errors.generic.description',
      descriptionWithId: 'transport.errors.generic.descriptionWithId',
    },
    fallbackCode: 'generic',
  });
}

/** Hook form of `transportErrorCopy`. */
export function useTransportError() {
  const { t } = useTranslation();
  return (error: unknown) => transportErrorCopy(t, error);
}

/** Field names of 422 DELIVERY_ADDRESS_REQUIRED (`delivery.street|postalCode|city|lat|lng`) that the server flagged. */
export function deliveryAddressFields(error: unknown): string[] {
  if (!isApiError(error) || error.code !== 'DELIVERY_ADDRESS_REQUIRED') return [];
  return error.errors
    .map(e => e.field)
    .filter((f): f is string => typeof f === 'string' && f.startsWith('delivery.'))
    .map(f => f.slice('delivery.'.length));
}
