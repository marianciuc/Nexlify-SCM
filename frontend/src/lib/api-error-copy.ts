import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import type { OperationError } from '@/components/overlays/FormDialog';

/**
 * The one API error → copy helper (vault 85 §5: title = what happened, text = why / what to do).
 *
 * Known codes are looked up under `{scope}.{CODE}.title|description`; a code counts as known when it is in
 * `known` or — without `known` — when its title key exists. Anything else gets the generic copy, with the
 * correlation id when the backend sent one.
 */
export interface ApiErrorCopy extends OperationError {
  /** API code; `fallbackCode` (default `UNKNOWN`, or the API code itself) when no copy exists. */
  code: string;
  title: string;
  description: string;
  status?: number;
  correlationId?: string;
}

export interface ApiErrorCopyOptions {
  /** i18n prefix of the per-code copy, e.g. `company.errors` → `company.errors.GEO_MISSING.title`. */
  scope: string;
  /** Generic copy for unknown codes / network errors. */
  generic: {
    title: string;
    description: string;
    /** Used instead of `description` when a correlation id is known (gets `{ id }`). */
    descriptionWithId?: string;
  };
  /** Codes that have copy; omit to detect by the presence of the title key. */
  known?: ReadonlySet<string>;
  /** Interpolation values for the per-code and generic texts. */
  params?: Record<string, unknown>;
  /** Leaf of the per-code body text (`description`, or `text` in the Sprzedaż copy). */
  textKey?: 'description' | 'text';
  /** Code reported for an unknown error (`generic` for the warehouse `data-error-code`). Default: the API code or `UNKNOWN`. */
  fallbackCode?: string;
}

export function apiErrorCopy(
  t: TFunction,
  error: unknown,
  options: ApiErrorCopyOptions
): ApiErrorCopy {
  const { scope, generic, known, params = {}, fallbackCode, textKey = 'description' } = options;
  const api = isApiError(error) ? error : undefined;
  const hasCopy = api
    ? known
      ? known.has(api.code)
      : Boolean(t(`${scope}.${api.code}.title`, { defaultValue: '' }))
    : false;
  if (api && hasCopy) {
    return {
      code: api.code,
      status: api.status,
      correlationId: api.correlationId,
      title: t(`${scope}.${api.code}.title`, params),
      description: t(`${scope}.${api.code}.${textKey}`, params),
    };
  }
  const correlationId = api?.correlationId;
  const id = correlationId ?? '—';
  return {
    code: fallbackCode ?? api?.code ?? 'UNKNOWN',
    status: api?.status,
    correlationId,
    title: t(generic.title, params),
    description:
      correlationId && generic.descriptionWithId
        ? t(generic.descriptionWithId, { ...params, id, correlationId: id })
        : t(generic.description, { ...params, id, correlationId: id }),
  };
}

/**
 * Same, `null` when there is no error (FormDialog `error` prop) and for a 402 plan restriction: that one is answered by
 * the global `PlanUpgradeDialog`, so the form must not show a second banner behind it.
 */
export function operationErrorCopy(
  t: TFunction,
  error: unknown,
  options: ApiErrorCopyOptions
): ApiErrorCopy | null {
  if (!error || isPlanRestriction(error)) return null;
  return apiErrorCopy(t, error, options);
}

/** API error code (`BID_OFFER_NOT_ACTIVE`, …) of a failed mutation, `generic` for a non-API error, `null` without error. */
export function apiErrorCode(error: unknown): string | null {
  if (!error) return null;
  return isApiError(error) ? error.code : 'generic';
}

/** "409 DELIVERY_QUOTE_CHANGED" label under / next to an error title. */
export const errorCodeLabel = (copy: Pick<ApiErrorCopy, 'status' | 'code'>) =>
  [copy.status, copy.code].filter(Boolean).join(' ');
