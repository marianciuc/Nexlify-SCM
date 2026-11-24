import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import type { OperationError } from '@/components/overlays/FormDialog';

/**
 * Mutation error → FormDialog Alert (85 §5: title = what happened, text = why / what to do).
 * Known API codes are looked up under `{scope}.errors.{CODE}`; anything else gets the generic copy with the
 * correlation id.
 */
export function operationError(t: TFunction, error: unknown, scope: 'admin.verification' | 'admin.moderation'): OperationError | null {
  if (!error) return null;
  if (isApiError(error)) {
    const key = `${scope}.errors.${error.code}`;
    if (t(`${key}.title`, { defaultValue: '' })) {
      return { title: t(`${key}.title`), description: t(`${key}.description`) };
    }
    return {
      title: t('admin.platform.errors.saveTitle'),
      description: error.correlationId
        ? t('admin.platform.errors.saveDescription', { id: error.correlationId })
        : t('admin.platform.errors.saveDescriptionNoId'),
    };
  }
  return { title: t('admin.platform.errors.saveTitle'), description: t('admin.platform.errors.saveDescriptionNoId') };
}
