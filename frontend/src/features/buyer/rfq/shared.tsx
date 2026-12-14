import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import type { BuyerRfq } from '@/api/rfq';
import type { OperationError } from '@/components/overlays/FormDialog';
import { apiErrorCopy } from '@/lib/api-error-copy';
import type { StateFrameProps } from '@/patterns/StateFrame';

import { BUYER_GENERIC_ERROR } from '../shared/api-error';

/** Route search shared by the request screens: URL overlays and fixture scenarios. */
export interface RfqRouteSearch {
  dialog?: string;
  scenario?: string;
  /** Seller of DRW-103 / DLG-115. */
  seller?: string;
}

export function validateRfqSearch(search: Record<string, unknown>): RfqRouteSearch {
  const pick = (key: keyof RfqRouteSearch) => (typeof search[key] === 'string' && search[key] ? { [key]: search[key] as string } : {});
  return { ...pick('dialog'), ...pick('scenario'), ...pick('seller') };
}

/** Codes with copy in `buyer.rfq.errors.*` (vault 82 X states of SCR-114…120, 85 §5). */
const KNOWN = new Set([
  'COMPANY_NOT_VERIFIED',
  'RFQ_DEADLINE_TOO_SOON',
  'RFQ_INCOMPLETE',
  'RFQ_NO_INVITATIONS',
  'RFQ_INVALID_TRANSITION',
  'RFQ_WEIGHTS_SUM_INVALID',
  'COUNTER_ROUND_USED',
  'COUNTER_PRICE_INVALID',
  'COUNTER_EMPTY',
  'FREE_TEXT_UNMAPPED',
  'BID_EXPIRED',
  'SELLER_BLOCKED',
  'SPLIT_NOT_ALLOWED',
  'AWARD_QTY_EXCEEDED',
  'OFFER_QTY_RULE',
]);

export interface RfqErrorCopy extends OperationError {
  code: string;
}

/** "Oferta wygasła (409 BID_EXPIRED)" + what to do. Unknown codes fall back to the generic 5xx text. */
export function rfqErrorCopy(t: TFunction, error: unknown, params: Record<string, unknown> = {}): RfqErrorCopy | null {
  if (!error) return null;
  const detail = isApiError(error) && error.detail && error.detail !== error.code ? error.detail : undefined;
  const copy = apiErrorCopy(t, error, { scope: 'buyer.rfq.errors', known: KNOWN, params: { name: detail ?? '', ...params }, generic: BUYER_GENERIC_ERROR });
  if (!KNOWN.has(copy.code) || !isApiError(error)) return copy;
  return { ...copy, title: t('buyer.rfq.errors.withCode', { title: copy.title, status: error.status, code: error.code }) };
}

/** Whole-page state of a request screen (loading / error / not found). */
export function rfqPageState(
  query: { isLoading: boolean; isError: boolean; data: BuyerRfq | null | undefined; refetch: () => unknown },
  t: TFunction,
  onBack: () => void,
): StateFrameProps | null {
  if (query.isLoading) return { type: 'loading' };
  if (query.isError) return { type: 'error', onRetry: () => void query.refetch() };
  if (!query.data) return { type: 'notFound', title: t('buyer.rfq.common.notFound'), description: t('buyer.rfq.common.notFoundText'), onBack };
  return null;
}

/** Requests whose bids can be compared (prices are visible after the deadline). */
export const canCompare = (rfq: Pick<BuyerRfq, 'status'>): boolean => rfq.status === 'CLOSED' || rfq.status === 'NEGOTIATING';

/** First word of a line name, lower-case ("folia", "taśma") — compact coverage lists. */
export const shortLineName = (name: string): string => name.split(/[\s,]+/)[0]!.toLowerCase();

/** Two leading words of a line name ("Folia stretch") — summary rows. */
export const briefLineName = (name: string): string => name.split(/[\s,]+/).slice(0, 2).join(' ');
