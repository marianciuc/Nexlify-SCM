import type { TFunction } from 'i18next';

import type { OperationError } from '@/components/overlays/FormDialog';
import { operationErrorCopy } from '@/lib/api-error-copy';

/** Generic platform copy for codes without their own text (85 §5). */
export const PLATFORM_GENERIC_ERROR = {
  title: 'admin.platform.errors.saveTitle',
  description: 'admin.platform.errors.saveDescriptionNoId',
  descriptionWithId: 'admin.platform.errors.saveDescription',
} as const;

/** Mutation error → FormDialog Alert; known codes under `{scope}.errors.{CODE}` (shared `lib/api-error-copy`). */
export function operationError(t: TFunction, error: unknown, scope: `admin.${string}`): OperationError | null {
  return operationErrorCopy(t, error, { scope: `${scope}.errors`, generic: PLATFORM_GENERIC_ERROR });
}
