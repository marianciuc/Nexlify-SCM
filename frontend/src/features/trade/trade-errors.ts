import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import type { OperationError } from '@/components/overlays/FormDialog';
import { apiErrorCopy } from '@/lib/api-error-copy';

/**
 * Order codes whose server message names the line / product / counterparty concerned (`Line 2 has no price`,
 * `Product FOL-STR-23 is archived`): it is shown as the description under the title.
 */
export const ORDER_ERROR_CODES = [
  'SALES_ORDER_NOT_FOUND',
  'SALES_ORDER_NOT_EDITABLE',
  'SALES_ORDER_INVALID_TRANSITION',
  'SALES_ORDER_LINE_PRICE_MISSING',
  'SALES_ORDER_EMPTY',
  'SALES_ORDER_OPEN_DOCUMENT',
  'SALES_ORDER_NOTHING_TO_ISSUE',
  'SALES_ORDER_PRODUCT_ARCHIVED',
  'PURCHASE_ORDER_NOT_FOUND',
  'PURCHASE_ORDER_NOT_EDITABLE',
  'PURCHASE_ORDER_INVALID_TRANSITION',
  'PURCHASE_ORDER_PRICE_MISSING',
  'PURCHASE_ORDER_EMPTY',
  'PURCHASE_ORDER_OPEN_DOCUMENT',
  'PURCHASE_ORDER_NOTHING_TO_RECEIVE',
  'PURCHASE_ORDER_PRODUCT_ARCHIVED',
  'TRADE_REPORT_RANGE_INVALID',
  'WAREHOUSE_NOT_FOUND',
] as const;
const SERVER_MESSAGE = new Set<string>([...ORDER_ERROR_CODES, 'SALES_ORDER_OVER_ISSUE']);

/** Codes of the direct sales and purchases API that have copy under `trade.errors.{CODE}`. */
const KNOWN = new Set([
  'COUNTERPARTY_NOT_FOUND',
  'COUNTERPARTY_ARCHIVED',
  'COUNTERPARTY_INVALID',
  'COUNTERPARTY_KIND_REQUIRED',
  'COUNTERPARTY_NIP_INVALID',
  'COUNTERPARTY_NIP_EXISTS',
  'COUNTERPARTY_ROLE_REQUIRED',
  'PRICE_LIST_NOT_FOUND',
  'PRICE_LIST_NAME_EXISTS',
  'PRICE_PERIOD_INVALID',
  'PRICE_QUANTITY_INVALID',
  'PRICE_TIER_INVALID',
  'PRODUCT_NOT_FOUND',
  'VALIDATION_FAILED',
  'SALES_ORDER_OVER_ISSUE',
  'SALES_ORDER_HAS_ADVANCES',
  ...ORDER_ERROR_CODES,
]);

export interface TradeErrorText extends OperationError {
  code: string;
  title: string;
  description: string;
}

/**
 * API error → copy (`trade.errors.{CODE}.title|description`). An unknown code falls back to the generic text, which
 * carries the correlation id; the server's own message of SALES_ORDER_OVER_ISSUE is shown as the description (it
 * names the product and the quantities).
 */
export function useTradeError() {
  const { t } = useTranslation();
  return (error: unknown): TradeErrorText => {
    const copy = apiErrorCopy(t, error, {
      scope: 'trade.errors',
      known: KNOWN,
      generic: {
        title: 'trade.errors.generic.title',
        description: 'trade.errors.generic.description',
        descriptionWithId: 'trade.errors.generic.descriptionWithId',
      },
      fallbackCode: 'generic',
    });
    if (isApiError(error) && SERVER_MESSAGE.has(error.code) && error.detail) {
      return { code: copy.code, title: copy.title, description: error.detail };
    }
    return { code: copy.code, title: copy.title, description: copy.description };
  };
}
