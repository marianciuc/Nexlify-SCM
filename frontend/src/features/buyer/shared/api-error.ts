import type { TFunction } from 'i18next';

import { apiErrorCopy as sharedApiErrorCopy, type ApiErrorCopy } from '@/lib/api-error-copy';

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
  'FINANCING_DECLINED',
  'FINANCING_AGREEMENT_NOT_FOUND',
  'FINANCING_INVALID_STATE',
]);

export type { ApiErrorCopy } from '@/lib/api-error-copy';
export { errorCodeLabel } from '@/lib/api-error-copy';

export const BUYER_GENERIC_ERROR = { title: 'buyer.errors.generic.title', description: 'buyer.errors.generic.description' } as const;

/**
 * Title + text for an API error ("what happened" + "why / what to do"). Unknown codes fall back to the
 * 5xx text with the correlation id. The code is shown under the title like in the Figma X frames.
 */
export function apiErrorCopy(t: TFunction, error: unknown, params: Record<string, unknown> = {}): ApiErrorCopy {
  return sharedApiErrorCopy(t, error, { scope: 'buyer.errors', known: KNOWN, params, generic: BUYER_GENERIC_ERROR });
}
