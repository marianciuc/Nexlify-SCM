import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorCopy, type ApiErrorCopy } from '@/lib/api-error-copy';

/** Codes of the courier API that have Polish copy under `courier.errors.{CODE}` (WS-7 spec §6). */
export const COURIER_ERROR_CODES = [
  'MODULE_NOT_ENABLED',
  'COURIER_PROVIDER_UNAVAILABLE',
  'COURIER_PROVIDER_TIMEOUT',
  'COURIER_PROVIDER_REJECTED',
  'COURIER_LABEL_NOT_READY',
  'COURIER_INVALID_STATE',
  'COURIER_SOURCE_INVALID',
  'COURIER_ALREADY_EXISTS',
  'COURIER_SIMULATION_UNAVAILABLE',
  'COURIER_PARAM_INVALID',
] as const;
const KNOWN = new Set<string>(COURIER_ERROR_CODES);

/** The carrier's own text of a rejection (`COURIER_PROVIDER_REJECTED`), shown after the Polish explanation. */
function carrierText(error: unknown): string {
  return isApiError(error) && error.code === 'COURIER_PROVIDER_REJECTED' ? error.detail.trim() : '';
}

/**
 * API error -> Polish copy of the courier section. A code without copy gets the generic text (with the correlation
 * id), never the raw code. The detail of a rejection by the carrier is appended, because it names the field to fix.
 */
export function courierErrorCopy(t: TFunction, error: unknown): ApiErrorCopy {
  const copy = apiErrorCopy(t, error, {
    scope: 'courier.errors',
    known: KNOWN,
    generic: {
      title: 'courier.errors.generic.title',
      description: 'courier.errors.generic.description',
      descriptionWithId: 'courier.errors.generic.descriptionWithId',
    },
    fallbackCode: 'generic',
  });
  const detail = carrierText(error);
  return detail ? { ...copy, description: `${copy.description} ${t('courier.errors.carrierSays', { text: detail })}` } : copy;
}

/** Hook form of `courierErrorCopy`. */
export function useCourierError() {
  const { t } = useTranslation();
  return (error: unknown) => courierErrorCopy(t, error);
}

/** Field errors of a 400/422 validation answer by field path (`receiver.email`, `address.postCode`, …). */
export function courierFieldErrors(error: unknown): Record<string, string> {
  if (!isApiError(error)) return {};
  const out: Record<string, string> = {};
  for (const e of error.errors) if (e.field && !out[e.field]) out[e.field] = e.message;
  return out;
}
