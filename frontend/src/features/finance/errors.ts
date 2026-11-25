import type { TFunction } from 'i18next';

import type { OperationError } from '@/components/overlays/FormDialog';
import { operationErrorCopy } from '@/lib/api-error-copy';

export type FinanceErrorScope = 'finance.rates' | 'finance.transfers' | 'finance.refunds' | 'finance.risk';

/** Mutation error → FormDialog Alert; known codes under `{scope}.errors.{CODE}` (shared `lib/api-error-copy`). */
export function financeOperationError(t: TFunction, error: unknown, scope: FinanceErrorScope): OperationError | null {
  return operationErrorCopy(t, error, {
    scope: `${scope}.errors`,
    generic: {
      title: 'finance.common.saveErrorTitle',
      description: 'finance.common.saveErrorDescriptionNoId',
      descriptionWithId: 'finance.common.saveErrorDescription',
    },
  });
}
