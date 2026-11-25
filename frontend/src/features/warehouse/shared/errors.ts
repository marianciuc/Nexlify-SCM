import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorParams } from '@/api/warehouse';
import type { OperationError } from '@/components/overlays/FormDialog';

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
]);

export interface WarehouseErrorText extends OperationError {
  code: string;
  title: string;
  description: string;
}

/** API error → Polish copy from 85 §5 (`warehouse.errors.{CODE}`); unknown codes fall back to the 5xx text. */
export function useWarehouseError() {
  const { t } = useTranslation();
  return (error: unknown, extra: Record<string, string> = {}): WarehouseErrorText | null => {
    if (!error) return null;
    const code = isApiError(error) && KNOWN.has(error.code) ? error.code : 'generic';
    const params = { ...apiErrorParams(error), ...extra };
    return {
      code,
      title: t(`warehouse.errors.${code}.title`, params),
      description: t(`warehouse.errors.${code}.description`, params),
    };
  };
}
