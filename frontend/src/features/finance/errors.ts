import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import type { OperationError } from '@/components/overlays/FormDialog';

export type FinanceErrorScope = 'finance.rates' | 'finance.transfers' | 'finance.refunds' | 'finance.risk';

/**
 * Mutation error → FormDialog Alert (85 §5: title = what happened, text = why / what to do). Known codes are looked
 * up under `{scope}.errors.{CODE}`; anything else gets the generic copy with the correlation id.
 */
export function financeOperationError(t: TFunction, error: unknown, scope: FinanceErrorScope): OperationError | null {
  if (!error) return null;
  if (isApiError(error)) {
    const key = `${scope}.errors.${error.code}`;
    if (t(`${key}.title`, { defaultValue: '' })) return { title: t(`${key}.title`), description: t(`${key}.description`) };
    return {
      title: t('finance.common.saveErrorTitle'),
      description: error.correlationId
        ? t('finance.common.saveErrorDescription', { id: error.correlationId })
        : t('finance.common.saveErrorDescriptionNoId'),
    };
  }
  return { title: t('finance.common.saveErrorTitle'), description: t('finance.common.saveErrorDescriptionNoId') };
}
