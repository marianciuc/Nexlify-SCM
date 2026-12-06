import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorParams } from '@/api/warehouse';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import type { OperationError } from '@/components/overlays/FormDialog';
import { apiErrorCopy } from '@/lib/api-error-copy';

const KNOWN = new Set([
  'HU_UNKNOWN',
  'HU_WRONG_STOP',
  'SEAL_REQUIRED',
  'DOCK_SLOT_INFEASIBLE',
  'DOCK_SLOT_LOCKED',
  'BATCH_ALREADY_CONSUMED',
  'ORDER_INVALID_TRANSITION',
  'HU_REQUIRED',
  'NOTHING_TO_PACK',
  'GEO_MISSING',
  'DOCUMENT_INVALID',
  'COSTING_PERIOD_CLOSED',
  'DOCUMENT_ALREADY_POSTED',
  'STOCKTAKE_SHORTAGE_RESERVED',
  'TRANSFER_NOT_INSERTABLE',
  'PROPOSAL_STALE',
  'PRODUCT_SKU_EXISTS',
  'PRODUCT_GTIN_EXISTS',
  'GTIN_INVALID',
  'PRODUCT_HAS_STOCK',
  'PRODUCT_PUBLISHED',
  'PRODUCT_NOT_FOUND',
  'PRODUCT_AMBIGUOUS',
  'UNIT_CONVERSION_INVALID',
  'LOCATION_CODE_EXISTS',
  'LOCATION_HAS_STOCK',
  'LOCATION_NOT_FOUND',
  'REORDER_POINT_INVALID',
  'STOCKTAKE_INVALID',
  'MIXUP_HINT_CLOSED',
  'MIXUP_HINT_NOT_FOUND',
  'IDEMPOTENCY_CONFLICT',
  'IMPORT_FILE_REJECTED',
  'IMPORT_FILE_TOO_LARGE',
  'VALIDATION_FAILED',
]);

export interface WarehouseErrorText extends OperationError {
  code: string;
  title: string;
  description: string;
}

export const WAREHOUSE_GENERIC_ERROR = {
  title: 'warehouse.errors.generic.title',
  description: 'warehouse.errors.generic.description',
} as const;

/** API error → Polish copy from 85 §5 (`warehouse.errors.{CODE}`); unknown codes fall back to the 5xx text. */
export function useWarehouseError() {
  const { t } = useTranslation();
  return (error: unknown, extra: Record<string, string> = {}): WarehouseErrorText | null => {
    if (!error) return null;
    // a 402 plan restriction is answered by the global upgrade dialog; no second "service unavailable" banner
    if (isPlanRestriction(error)) return null;
    // the gateway bucket of /imports/** (5 POST per minute) answers 429 with a body of its own: one copy for any code
    if (isApiError(error) && error.status === 429) {
      return {
        code: 'RATE_LIMITED',
        title: t('warehouse.errors.RATE_LIMITED.title'),
        description: t('warehouse.errors.RATE_LIMITED.description'),
      };
    }
    // a cost-blind role saved a NEW receipt line without a typed price: 422 DOCUMENT_INVALID {row: n, reason: price}
    if (isApiError(error) && error.status === 422 && error.code === 'DOCUMENT_INVALID') {
      const params = apiErrorParams(error);
      if (params.reason === 'price' && params.row) {
        return {
          code: 'DOCUMENT_INVALID',
          title: t('warehouse.errors.DOCUMENT_INVALID.title'),
          description: t('warehouse.errors.DOCUMENT_PRICE_REQUIRED.description', { row: params.row }),
        };
      }
    }
    const { code, title, description } = apiErrorCopy(t, error, {
      scope: 'warehouse.errors',
      known: KNOWN,
      params: { ...apiErrorParams(error), ...extra },
      generic: WAREHOUSE_GENERIC_ERROR,
      fallbackCode: 'generic',
    });
    return { code, title, description };
  };
}
