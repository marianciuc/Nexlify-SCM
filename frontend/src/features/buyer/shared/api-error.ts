import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import type { OperationError } from '@/components/overlays/FormDialog';

/** Codes with copy in `buyer.errors.*` (vault 85 §5). */
const KNOWN = new Set([
  'COMPANY_NOT_VERIFIED',
  'GEO_MISSING',
  'OFFER_QTY_RULE',
  'DELIVERY_QUOTE_CHANGED',
  'ORDER_RISK_TOO_MANY_UNPAID',
  'ORDER_INVALID_TRANSITION',
  'PAYMENT_AMOUNT_EXCEEDS_BALANCE',
  'INVOICE_NOT_PAYABLE',
  'DISPUTE_EXISTS',
  'DISPUTE_WINDOW_CLOSED',
  'IDEMPOTENCY_IN_PROGRESS',
  'CATALOG_SKU_INACTIVE',
]);

export interface ApiErrorCopy extends OperationError {
  code: string;
  status?: number;
  correlationId?: string;
}

/**
 * Title + text for an API error ("what happened" + "why / what to do"). Unknown codes fall back to the
 * 5xx text with the correlation id. The code is shown under the title like in the Figma X frames.
 */
export function apiErrorCopy(t: TFunction, error: unknown, params: Record<string, unknown> = {}): ApiErrorCopy {
  if (isApiError(error) && KNOWN.has(error.code)) {
    return {
      code: error.code,
      status: error.status,
      correlationId: error.correlationId,
      title: t(`buyer.errors.${error.code}.title`, params),
      description: t(`buyer.errors.${error.code}.description`, params),
    };
  }
  const correlationId = isApiError(error) ? error.correlationId : undefined;
  return {
    code: isApiError(error) ? error.code : 'UNKNOWN',
    status: isApiError(error) ? error.status : undefined,
    correlationId,
    title: t('buyer.errors.generic.title'),
    description: t('buyer.errors.generic.description', { correlationId: correlationId ?? '—' }),
  };
}

/** "409 DELIVERY_QUOTE_CHANGED" label under / next to the title. */
export const errorCodeLabel = (copy: ApiErrorCopy) => [copy.status, copy.code].filter(Boolean).join(' ');
