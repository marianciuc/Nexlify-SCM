import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import type { OperationError } from '@/components/overlays/FormDialog';
import { apiErrorCopy } from '@/lib/api-error-copy';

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
    if (isApiError(error) && error.code === 'SALES_ORDER_OVER_ISSUE' && error.detail) {
      return { code: copy.code, title: copy.title, description: error.detail };
    }
    return { code: copy.code, title: copy.title, description: copy.description };
  };
}
