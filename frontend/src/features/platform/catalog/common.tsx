import type { TFunction } from 'i18next';
import { Check, Merge, Minus, Package } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { productLifecycle } from '@/api/platform/catalog-admin-queries';
import type { MasterProductAdmin } from '@/api/platform/catalog-admin-types';
import type { OperationError } from '@/components/overlays/FormDialog';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { operationErrorCopy } from '@/lib/api-error-copy';
import { formatNumber } from '@/lib/format';

import { PLATFORM_GENERIC_ERROR } from '../common/errors';

/** Similarity score "0,88". */
export const formatScore = (score: number) => formatNumber(score, { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Score chip of the SCR-704 header ("Wynik 0,88"). */
export function ScoreChip({ score }: { score: number }) {
  const { t } = useTranslation();
  return <StatusChip tone='warning' icon={Merge} label={t('admin.catalogAdmin.merge.score', { score: formatScore(score) })} size='md' />;
}

/** SCR-706/707 lifecycle chip: masterProduct registry + "Wycofywany" (DISCONTINUED, offers running out). */
export function ProductLifecycleChip({ product, size = 'sm' }: { product: Pick<MasterProductAdmin, 'status' | 'phasingOut'>; size?: StatusChipSize }) {
  const { t } = useTranslation();
  const lifecycle = productLifecycle(product);
  if (lifecycle === 'PHASING_OUT') {
    return <StatusChip tone='warning' icon={Package} label={t('admin.catalogAdmin.lifecycle.PHASING_OUT')} size={size} />;
  }
  if (lifecycle === 'DISCONTINUED') {
    return <StatusChip tone='muted' icon={Package} label={t('status.masterProduct.DISCONTINUED')} size={size} />;
  }
  return <StatusChip machine='masterProduct' status={product.status} size={size} />;
}

/** SCR-705 Wymagalność: Wymagany (success ✓) / Opcjonalny (muted −). */
export function RequirementChip({ required }: { required: boolean }) {
  const { t } = useTranslation();
  return required ? (
    <StatusChip tone='success' icon={Check} label={t('admin.catalogAdmin.attributes.required')} />
  ) : (
    <StatusChip tone='muted' icon={Minus} label={t('admin.catalogAdmin.attributes.optional')} />
  );
}

/** Mutation error → FormDialog Alert; known codes under `admin.catalogAdmin.errors.{CODE}`. */
export function catalogError(t: TFunction, error: unknown): OperationError | null {
  return operationErrorCopy(t, error, { scope: 'admin.catalogAdmin.errors', generic: PLATFORM_GENERIC_ERROR });
}
